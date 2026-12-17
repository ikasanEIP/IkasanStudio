"""Exercise one foreground application from an inspected ZIP. Never start or reset a flow."""
import base64
from collections.abc import Callable
import http.client
import json
import os
import socket
import subprocess
import sys
import time
import uuid
import zipfile

from .distribution import check, sha256


class BindingError(ValueError):
    """The running component failed the fixture's configuration assertion."""

    def __init__(self, message: str):
        super().__init__(message)


class FileProbe:
    """Public example. Observe the module-local flow state and consume two separate files."""

    def __init__(self, root, port):
        self.root = root
        self.port = port
        self.instance = None
        for folder in ("inbox", "receipts"):
            (root / folder).mkdir()

    def ready(self):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=3)
        try:
            auth = base64.b64encode(b"admin:admin").decode()
            connection.request("GET", "/acceptance/rest/moduleControl/acceptance",
                               headers={"Authorization": "Basic " + auth, "Accept": "application/json"})
            response = connection.getresponse()
            if response.status != 200:
                return False
            data = json.load(response)
            flows = data.get("flows") or []
            return (data.get("name") == "acceptance" and len(flows) == 1 and
                    flows[0].get("name") == "Delivery" and flows[0].get("state") == "running")
        except (OSError, http.client.HTTPException):
            return False
        finally:
            connection.close()

    def deliver(self, phase, timeout, alive):
        token = uuid.uuid4().hex
        name = phase + ".txt"
        pending = self.root / (name + ".tmp")
        pending.write_text(token, encoding="utf-8")
        pending.rename(self.root / "inbox" / name)
        receipt = self.root / "receipts" / name
        deadline = time.monotonic() + timeout
        while not receipt.is_file():
            alive()
            check(self.ready(), "Delivery flow left RUNNING while waiting for " + phase)
            check(time.monotonic() < deadline, "Timed out waiting for " + phase + " receipt")
            time.sleep(0.5)
        marker, instance, observed = receipt.read_text(encoding="utf-8").splitlines()
        if marker != "bound":
            raise BindingError("The producer did not bind acceptance.marker from application settings")
        check(observed == token, "Receipt payload mismatch for " + phase)
        check(instance and (self.instance is None or instance == self.instance), "Producer instance changed")
        self.instance = instance


class ExternalProbe:
    """Transport-specific checks live with the trusted test project, outside the pack JAR."""

    def __init__(self, script, root, port, timeout):
        self.script = script.resolve(strict=True)
        self.root = root
        self.env = dict(os.environ, STUDIO_PORT=str(port))
        self.timeout = timeout
        self.instance = None

    def call(self, phase, timeout, token=""):
        result = subprocess.run([sys.executable, "-B", str(self.script), phase], cwd=self.root,
                                env=dict(self.env, STUDIO_TOKEN=token), capture_output=True, timeout=timeout)
        check(result.returncode == 0, f"External probe failed at {phase} (exit {result.returncode})")
        try:
            evidence = json.loads(result.stdout)
        except (UnicodeError, ValueError):
            raise ValueError(f"Expected JSON on stdout from the {phase} probe") from None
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

    def deliver(self, phase, timeout, alive):
        token = uuid.uuid4().hex
        result = self.call(phase, timeout, token)
        check(result.get("delivered") is True and result.get("correlation") == token,
              "Probe did not confirm the expected correlated output for " + phase)


def exercise(process: subprocess.Popen, probe: FileProbe | ExternalProbe, timeout: float, idle: float,
             stage: Callable[[str], None]) -> None:
    def alive():
        check(process.poll() is None, "Application exited. Review application.log")

    deadline = time.monotonic() + timeout
    while True:
        alive()
        if probe.ready():
            break
        check(time.monotonic() < deadline, "Application did not become ready. Review application.log and flow state")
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
    probe = (ExternalProbe(args.probe, root, port, args.timeout) if args.probe else FileProbe(root, port))
    command = [java]
    if details["classifier"] == "dist":
        command += ["-cp", os.pathsep.join(("config", "lib/*")), "org.ikasan.studio.boot.Application"]
    else:
        command += ["-jar", details["application"]]
    command += ["--server.address=127.0.0.1", f"--server.port={port}"]
    with (output / "application.log").open("wb") as log:
        process = subprocess.Popen(command, cwd=root, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            exercise(process, probe, args.timeout, args.idle_seconds, stage)
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
