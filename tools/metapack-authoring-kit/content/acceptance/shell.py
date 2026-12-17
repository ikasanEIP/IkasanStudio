"""Launch the packaged Shell and supervise only the JVM it starts for this run."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import time

from .distribution import check


def started_module(log):
    # Both Shell profiles print a JSON result amid normal JVM logs. Exit 0 alone
    # also covers an already-running module, which must never be stopped here.
    for line in reversed(log.read_text(encoding="utf-8", errors="replace").splitlines()):
        if not line.strip().startswith("{"):
            continue
        try:
            result = json.loads(line)
        except ValueError:
            continue
        if result.get("operation") == "start" and result.get("type") == "Module":
            pid = result.get("pid")
            if result.get("running") is True and type(pid) is int and pid > 0:
                return pid
    raise ValueError("Shell did not report a newly started module PID. Check shell.log for launch errors or an existing module.")


class ShellModule:
    def __init__(self, pid, owns):
        self.pid = pid
        self.owns = owns
        check(self.owns(pid), "Shell reported a process outside this run or the module exited. Check shell.log and logs/.")

    def poll(self):
        return None if self.owns(self.pid) else 1


def _in_group(pid, group):
    try:
        return os.getpgid(pid) == group
    except ProcessLookupError:
        return False


@contextmanager
def _posix_shell(script, root, env, stream, timeout):
    launcher = subprocess.Popen(["bash", "./" + script, "start-module"], cwd=root, env=env,
                                stdout=stream, stderr=subprocess.STDOUT, start_new_session=True)
    try:
        check(launcher.wait(timeout=timeout) == 0, "Shell launcher failed. Check shell.log.")
        yield lambda pid: _in_group(pid, launcher.pid)
    finally:
        # The script and Shell have normally exited already. The module inherits their private group.
        try:
            os.killpg(launcher.pid, signal.SIGTERM)
            until = time.monotonic() + 15
            while time.monotonic() < until:
                launcher.poll()
                os.killpg(launcher.pid, 0)
                time.sleep(0.1)
            os.killpg(launcher.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        launcher.wait(timeout=5)


@contextmanager
def _windows_shell(script, root, env, stream, timeout):
    # Assign a waiting child to a dedicated Windows job *before* allowing the .bat
    # to run. The script exits before its JVM. A taskkill by name could hit another project.
    import ctypes
    from ctypes import wintypes as win
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)

    def api(name, result, *args):
        func = getattr(kernel, name)
        func.restype = result
        func.argtypes = args
        return func

    create = api("CreateJobObjectW", win.HANDLE, win.LPVOID, win.LPCWSTR)
    assign = api("AssignProcessToJobObject", win.BOOL, win.HANDLE, win.HANDLE)
    terminate = api("TerminateJobObject", win.BOOL, win.HANDLE, win.UINT)
    close = api("CloseHandle", win.BOOL, win.HANDLE)
    open_process = api("OpenProcess", win.HANDLE, win.DWORD, win.BOOL, win.DWORD)
    in_job = api("IsProcessInJob", win.BOOL, win.HANDLE, win.HANDLE, ctypes.POINTER(win.BOOL))
    wait = api("WaitForSingleObject", win.DWORD, win.HANDLE, win.DWORD)
    job = create(None, None)
    if not job:
        raise ctypes.WinError(ctypes.get_last_error())

    def owns(pid):
        handle = open_process(0x00101000, False, pid)  # SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION
        if not handle:
            return False
        try:
            member = win.BOOL()
            return bool(in_job(handle, job, ctypes.byref(member)) and member.value and wait(handle, 0) == 258)
        finally:
            close(handle)

    gate = ("import subprocess,sys\n"
            "if sys.stdin.buffer.read(1) != b'1': sys.exit(1)\n"
            "sys.exit(subprocess.call(sys.argv[1:]))")
    command = [sys.executable, "-I", "-c", gate, str(Path(os.environ["SystemRoot"]) / "System32/cmd.exe"),
               "/d", "/c", script, "start-module"]
    try:
        with subprocess.Popen(command, cwd=root, env=env, stdin=subprocess.PIPE,
                              stdout=stream, stderr=subprocess.STDOUT) as launcher:
            try:
                handle = open_process(0x0101, False, launcher.pid)  # PROCESS_SET_QUOTA | PROCESS_TERMINATE
                if not handle:
                    raise ctypes.WinError(ctypes.get_last_error())
                try:
                    if not assign(job, handle):
                        raise ctypes.WinError(ctypes.get_last_error())
                finally:
                    close(handle)
                launcher.communicate(b"1", timeout=timeout)
                check(launcher.returncode == 0, "Shell launcher failed. Check shell.log.")
                yield owns
            finally:
                if not terminate(job, 1):
                    raise ctypes.WinError(ctypes.get_last_error())
    finally:
        close(job)


@contextmanager
def launch(root, env, java, port, timeout, service):
    name = "ikasan-config-service" if service else "ikasan-simple"
    script = name + (".bat" if os.name == "nt" else ".sh")
    driver = _windows_shell if os.name == "nt" else _posix_shell
    log = root.parent.parent / "shell.log"
    options = dict(env, SERVER_ADDRESS="127.0.0.1", SERVER_PORT=str(port))
    options.setdefault("JAVA_HOME", str(Path(java).resolve().parents[1]))
    # Upstream scripts expand the working directory without quotes.
    check(not any(c.isspace() for c in str(root)), "Use an output path without spaces for the packaged Shell scripts.")
    with log.open("xb") as stream, driver(script, root, options, stream, timeout) as owns:
        yield ShellModule(started_module(log), owns)
