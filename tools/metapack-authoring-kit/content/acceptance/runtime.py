"""Exercise a single application from an inspected ZIP. Never start or reset a flow."""
from collections.abc import Callable
from contextlib import ExitStack, contextmanager
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time
import uuid
import zipfile

from . import shell
from .distribution import check, sha256
from .probe import BindingError, configuration_matches, delivery, module_running, read_receipt, status_path


class FileProbe:
    """Observe the module-local flow and check one independently produced receipt per message."""

    def __init__(self, root, port, *, module="acceptance", flow="Delivery", path=None, auth="basic",
                 expected=None, evidence=None):
        self.root = root
        self.status = dict(port=port, module=module, flow=flow, path=status_path(module, path=path), auth=auth)
        self.expected = expected
        self.evidence = evidence
        self.instance = None
        for folder in ("inbox", "receipts"):
            (root / folder).mkdir(exist_ok=True)

    def ready(self):
        return module_running(**self.status)

    def deliver(self, phase: str, timeout: float, alive: Callable[[], None]) -> None:
        token = uuid.uuid4().hex
        name = phase + ".txt"
        pending = self.root / (name + ".tmp")
        if self.evidence:
            # The application can consume/delete the original before an assertion fails.
            (self.evidence / name).write_text(token, encoding="utf-8")
        with pending.open("x", encoding="utf-8") as stream:
            stream.write(token)
        check(not (self.root / "inbox" / name).exists(), "Input already exists for " + phase)
        pending.rename(self.root / "inbox" / name)
        receipt = self.root / "receipts" / (phase + ".json" if self.expected is not None else name)

        def check_flow() -> None:
            alive()
            check(self.ready(), "Delivery flow left RUNNING while waiting for " + phase)

        raw = read_receipt(receipt, timeout=timeout, while_waiting=check_flow)
        if self.evidence:
            (self.evidence / ("receipt-" + receipt.name)).write_bytes(raw)
        if self.expected is None:
            lines = raw.decode().splitlines()
            check(len(lines) == 3, "Expected three lines in " + receipt.name)
            marker, instance, observed = lines
            if marker != "bound":
                raise BindingError("The producer did not bind acceptance.marker from application settings")
        else:
            data = json.loads(raw)
            check(isinstance(data, dict), "Expected a JSON receipt object in " + receipt.name)
            if not configuration_matches(data.get("configuration"), self.expected):
                raise BindingError("Effective configuration mismatch in " + receipt.name)
            instance, observed = data.get("instance"), data.get("correlation")
        delivery(observed, token)
        check(isinstance(instance, str) and instance.strip() and (self.instance is None or instance == self.instance),
              "Producer instance changed or missing")
        self.instance = instance


class ExternalProbe:
    """Transport-specific checks live with the trusted test project, outside the pack JAR."""

    def __init__(self, script, root, port, timeout, *, log=None, module="acceptance", flow="Delivery",
                 path=None, auth="basic"):
        self.script = script.resolve(strict=True)
        self.root = root
        self.env = dict(os.environ, STUDIO_PORT=str(port), STUDIO_MODULE_NAME=module, STUDIO_FLOW_NAME=flow,
                        STUDIO_STATUS_PATH=status_path(module, path=path), STUDIO_PROBE_AUTH=auth,
                        STUDIO_PROBE_HOME=str(Path(__file__).resolve().parents[1]))
        self.log = log
        self.timeout = timeout
        self.instance = None

    def call(self, phase, timeout, token=""):
        hint = "See probe-stderr.log." if self.log else "Retry with --probe-log for private stderr."
        if self.log:
            self.log.write(f"\n--- {phase} ---\n".encode())
            self.log.flush()
        try:
            result = subprocess.run([sys.executable, "-B", str(self.script), phase], cwd=self.root,
                                    env=dict(self.env, STUDIO_TOKEN=token, STUDIO_TIMEOUT=str(timeout)),
                                    stdout=subprocess.PIPE, stderr=self.log or subprocess.DEVNULL, timeout=timeout)
        except subprocess.TimeoutExpired:
            raise ValueError(f"External probe timed out at {phase}. {hint}") from None
        check(result.returncode == 0, f"External probe failed at {phase} (exit {result.returncode}). {hint}")
        try:
            evidence = json.loads(result.stdout)
        except (UnicodeError, ValueError):
            raise ValueError(f"Expected JSON on stdout from the {phase} probe. {hint}") from None
        check(isinstance(evidence, dict), "Expected a JSON object from the external probe")
        return evidence

    def ready(self):
        status = self.call("ready", min(self.timeout, 10))
        if status.get("ready") is not True:
            return False
        instance = status.get("instance")
        check(isinstance(instance, str) and instance.strip(), "Probe must identify the running flow instance")
        if status.get("configurationVerified") is not True:
            raise BindingError("Probe did not verify effective configuration")
        check(self.instance is None or self.instance == instance, "Flow instance changed")
        self.instance = instance
        return True

    def deliver(self, phase: str, timeout: float, alive: Callable[[], None]) -> None:
        token = uuid.uuid4().hex
        result = self.call(phase, timeout, token)
        check(result.get("delivered") is True and result.get("correlation") == token,
              "Probe did not confirm the expected correlated output for " + phase)


def exercise(process: subprocess.Popen | shell.ShellModule, probe: FileProbe | ExternalProbe, timeout: float, idle: float,
             stage: Callable[[str], None]) -> None:
    def alive() -> None:
        check(process.poll() is None, "Application exited. Review application.log or the Shell module logs under unpacked/.")

    deadline = time.monotonic() + timeout
    while True:
        alive()
        if probe.ready():
            break
        check(time.monotonic() < deadline, "Application did not become ready. Check the module, flow name, REST path and logs.")
        time.sleep(0.5)
    alive()

    def running():
        alive()
        check(probe.ready(), "Flow lost readiness")
        alive()

    stage("firstDelivery")
    probe.deliver("first", timeout, alive)
    running()
    stage("idleReadiness")
    until = time.monotonic() + idle
    while time.monotonic() < until:
        time.sleep(max(0, min(1, until - time.monotonic())))
        running()
    stage("laterDelivery")
    probe.deliver("later", timeout, alive)
    running()


@contextmanager
def foreground(output, root, details, java, env, port):
    command = [java]
    if details["classifier"] == "dist":
        command += ["-cp", os.pathsep.join(("config", "lib/*")), "org.ikasan.studio.boot.Application"]
    else:
        command += ["-jar", details["application"]]
    command += ["--server.address=127.0.0.1", f"--server.port={port}"]
    with (output / "application.log").open("wb") as log:
        process = subprocess.Popen(command, cwd=root, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            yield process
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def run_application(output, archive, details, java, env, args, stage):
    check(sha256(archive) == details["sha256"], "The inspected ZIP has changed")
    extraction = output / "unpacked"
    extraction.mkdir()
    with zipfile.ZipFile(archive) as bundle:
        bundle.extractall(extraction)
    root = extraction / details["root"]
    with socket.socket() as available:
        available.bind(("127.0.0.1", args.port))
        port = available.getsockname()[1]
    with ExitStack() as stack:
        options = dict(module=args.module_name, flow=args.flow_name, path=args.status_path, auth=args.probe_auth)
        if args.probe:
            log = stack.enter_context((output / "probe-stderr.log").open("xb")) if args.probe_log else None
            probe = ExternalProbe(args.probe, root, port, args.timeout, log=log, **options)
            evidence = output / "probe-evidence"
            evidence.mkdir()
            probe.env["STUDIO_EVIDENCE"] = str(evidence)
        else:
            evidence = output / "file-evidence"
            evidence.mkdir()
            probe = FileProbe(root, port, expected=args.expected_settings, evidence=evidence, **options)
        if args.shell_launch:
            service = details["profile"] == "IKASAN_SHELL_CONFIG_SERVICE"
            process = stack.enter_context(shell.launch(root, env, java, port, args.timeout, service))
        else:
            process = stack.enter_context(foreground(output, root, details, java, env, port))
        exercise(process, probe, args.timeout, args.idle_seconds, stage)
