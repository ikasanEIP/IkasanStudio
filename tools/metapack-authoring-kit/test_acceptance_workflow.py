import base64
import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

with patch.object(sys, "path", [str(Path(__file__).resolve().parent / "content"), *sys.path]):
    import verify_application as runner
    from acceptance import probe, runtime, shell


class WorkflowTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.out = self.root / "evidence"

    def args(self, *extra):
        return runner.arguments(["--output", str(self.out), *extra])

    def test_custom_module_context_auth_and_named_flow(self):
        flows = [dict(name="Other", state="stopped"), dict(name="Publish", state="running")]
        with (patch.object(probe.http.client, "HTTPConnection") as connect,
              patch.dict(os.environ, {"STUDIO_PROBE_USERNAME": "reader", "STUDIO_PROBE_PASSWORD": "sample"},
                         clear=True)):
            client = connect.return_value
            client.getresponse.side_effect = [
                Mock(status=200, read=Mock(return_value=json.dumps(dict(name="Orders", flows=flows)))),
                Mock(status=401)]
            path = probe.status_path("Orders", "/studio/")
            self.assertTrue(probe.module_running(port=9020, module="Orders", flow="Publish", path=path))
            connect.assert_called_once_with("127.0.0.1", 9020, timeout=3)
            self.assertEqual(("GET", "/studio/rest/moduleControl/Orders"), client.request.call_args.args)
            auth = "Basic " + base64.b64encode(b"reader:sample").decode()
            self.assertEqual(auth, client.request.call_args.kwargs["headers"]["Authorization"])
            with self.assertRaisesRegex(ValueError, "401"):
                probe.module_running(port=9020, module="Orders", flow="Publish", path="/status", auth="none")
            self.assertNotIn("Authorization", client.request.call_args.kwargs["headers"])

    def test_probe_cannot_redirect_credentials_and_rejects_ambiguous_options(self):
        for options in (("--status-path", "https://example.org"), ("--status-path", "//elsewhere"),
                        ("--context-path", "/home?query"), ("--probe-log",), ("--check-offline",),
                        ("--file-probe", "expected.json", "--runtime"),
                        ("--model", "model.json", "--runtime", "--file-probe", "settings", "--probe", "probe.py")):
            with self.subTest(options=options), contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                self.args(*options)
        with patch.dict(os.environ, {"STUDIO_PROBE_BEARER": "fake"}, clear=True):
            self.assertEqual({"Authorization": "Bearer fake"}, probe._authorization("bearer"))

    def test_strict_effective_settings_and_correlated_delivery(self):
        self.assertTrue(probe.readiness("id", {"debug": False, "count": 2}, {"debug": False})["configurationVerified"])
        for actual in ({}, {"debug": 0}, {"debug": "false"}, None):
            self.assertFalse(probe.configuration_matches(actual, {"debug": False}))
        with self.assertRaises(ValueError):
            probe.configuration_matches({}, {})
        with patch.dict(os.environ, {"STUDIO_TOKEN": "unique"}):
            self.assertEqual({"correlation": "unique", "delivered": True}, probe.delivery("unique"))
            with self.assertRaisesRegex(ValueError, "mismatch"):
                probe.delivery("stale")

    def test_receipt_read_preserves_bytes_and_times_out_without_a_delivery(self):
        path = self.root / "output.bin"
        with patch.dict(os.environ, {"STUDIO_TIMEOUT": "0.5"}):
            with self.assertRaisesRegex(ValueError, "Timed out waiting for output.bin"):
                probe.read_receipt(path)
        path.write_bytes(b"\x00\xff")
        self.assertEqual(b"\x00\xff", probe.read_receipt(path, timeout=1))

    def test_external_readiness_mismatch_is_a_binding_failure(self):
        custom = runtime.ExternalProbe(Path(__file__), self.root, 12000, 5)
        result = probe.readiness("one", {"enabled": "false"}, {"enabled": False})
        with patch.object(custom, "call", return_value=result), self.assertRaises(probe.BindingError):
            custom.ready()
        self.assertIsNone(custom.instance)

    def test_json_file_probe_requires_actual_values_instance_and_token_and_retains_failures(self):
        self.out.mkdir()
        file_probe = runtime.FileProbe(self.root, 9010, expected={"debug": False}, evidence=self.out)
        good = dict(configuration={"debug": False}, instance="stable", correlation="payload")
        for phase, override, failure in (("first", {}, None), ("wrong", {"correlation": "old"}, "mismatch"),
                                         ("restarted", {"instance": "new"}, "instance"),
                                         ("later", {"configuration": {"debug": 0}}, "configuration")):
            receipt = self.root / "receipts" / (phase + ".json")
            receipt.write_text(json.dumps({**good, **override}))
            with patch.object(runtime.uuid, "uuid4", return_value=Mock(hex="payload")):
                if failure:
                    with self.assertRaisesRegex(ValueError, failure):
                        file_probe.deliver(phase, 1, lambda: None)
                else:
                    file_probe.deliver(phase, 1, lambda: None)
            self.assertEqual("payload", (self.out / (phase + ".txt")).read_text())
            self.assertEqual(receipt.read_bytes(), (self.out / ("receipt-" + receipt.name)).read_bytes())

    def test_external_probe_can_use_public_helpers_and_opt_in_to_private_diagnostics(self):
        script = self.root / "custom.py"
        script.write_text("""
import json, os, sys
sys.path.insert(0, os.environ["STUDIO_PROBE_HOME"])
from acceptance.probe import readiness
assert os.environ["STUDIO_STATUS_PATH"] == "/Orders/rest/moduleControl/Orders"
if sys.argv[1] == "ready":
    print(json.dumps(readiness("one", {"count": 0}, {"count": 0})))
else:
    print("sensitive diagnostics", file=sys.stderr)
    print("stdout is reserved")
    sys.exit(7)
""")
        for enabled in (False, True):
            log = self.root / "probe-stderr.log"
            with (log.open("xb") if enabled else contextlib.nullcontext()) as stream:
                custom = runtime.ExternalProbe(script, self.root, 12000, 5, module="Orders", log=stream)
                self.assertTrue(custom.ready())
                with self.assertRaisesRegex(ValueError, r"first \(exit 7\)") as error:
                    custom.call("first", 5)
            self.assertNotIn("sensitive diagnostics", str(error.exception))
            self.assertEqual(enabled, log.exists())
            if enabled:
                self.assertIn("probe-stderr.log", str(error.exception))
                self.assertIn("--- first ---", log.read_text())
                self.assertIn("sensitive diagnostics", log.read_text())
                self.assertNotIn("stdout is reserved", log.read_text())
            else:
                self.assertIn("--probe-log", str(error.exception))

    def test_log_survives_probe_timeout(self):
        with (self.root / "probe.log").open("xb") as log:
            custom = runtime.ExternalProbe(Path(__file__), self.root, 12000, 1, log=log)
            with (patch.object(subprocess, "run", side_effect=subprocess.TimeoutExpired("probe", 1)),
                  self.assertRaisesRegex(ValueError, "timed out at later.*probe-stderr.log")):
                custom.call("later", 1)

    def test_preflight_reports_all_conflicts_before_copying(self):
        src = self.root / "java"
        src.mkdir()
        for name in ("New.java", "Existing.java", "Studio.java"):
            (src / name).touch()
        for module, name in (("jar", "Existing.java"), ("generated", "Studio.java")):
            target = self.out / module / "src/main/java" / name
            target.parent.mkdir(parents=True)
            target.write_text("preserved")
        args = self.args("--sources", str(self.root), "--model", "custom.json")
        with self.assertRaisesRegex(ValueError, "generated/src/main/java/Studio.java.*jar/src/main/java/Existing.java"):
            runner.developer_files(args, self.out, None)
        self.assertFalse((self.out / "jar/src/main/java/New.java").exists())
        self.assertEqual("preserved", target.read_text())

    def test_offline_repeat_must_succeed_and_keeps_repository_settings(self):
        args = self.args("--resolve", "--check-offline", "--repository", str(self.root / "cache"))
        report = runner.Report(self.root, "packaging")
        report.data["pack"] = {"javaVersion": 25}
        responses = [Mock(stdout="Apache Maven 3.8.6\nJava version: 25.0.1", returncode=0),
                     Mock(returncode=0), Mock(returncode=1)]
        with (patch.dict(os.environ, {"STUDIO_PROBE_PASSWORD": "secret", "PATH": os.environ["PATH"]}, clear=True),
              patch.object(runner.shutil, "which", side_effect=lambda name, **_: name),
              patch.object(subprocess, "run", side_effect=responses) as run,
              self.assertRaisesRegex(ValueError, "offline-build.log")):
            runner.build(args, self.root, self.root, report)
        self.assertNotIn("-o", run.call_args_list[1].args[0])
        self.assertIn("-o", run.call_args_list[2].args[0])
        self.assertIn("-Dmaven.repo.local=" + str(args.repository.resolve()), run.call_args_list[2].args[0])
        self.assertNotIn("STUDIO_PROBE_PASSWORD", run.call_args_list[2].kwargs["env"])
        self.assertEqual("FAIL", report.data["build"]["offlineRepeat"])

    def test_missing_offline_artifact_hint_does_not_copy_repository_url(self):
        log = self.root / "build.log"
        log.write_text("[ERROR] Cannot access https://private.example in offline mode and the artifact org.example:lib:jar:1.0 has not been downloaded")
        hint = runner.maven_failure(log, True)
        self.assertIn("org.example:lib:jar:1.0", hint)
        self.assertIn("--resolve --check-offline", hint)
        self.assertNotIn("private.example", hint)

    def test_shell_requires_a_new_owned_module_and_reports_loss(self):
        log = self.root / "shell.log"
        result = dict(operation="start", type="Module", running=True)
        log.write_text(json.dumps(result))
        with self.assertRaisesRegex(ValueError, "newly started"):
            shell.started_module(log)
        log.write_text("Startup\n" + json.dumps(dict(result, pid=42)))
        pid = shell.started_module(log)
        with self.assertRaisesRegex(ValueError, "outside"):
            shell.ShellModule(pid, lambda _: False)
        process = shell.ShellModule(pid, Mock(side_effect=[True, True, False]))
        self.assertIsNone(process.poll())
        self.assertIsNotNone(process.poll())

    def test_shell_launch_checks_the_selected_script_and_cleans_up_on_failure(self):
        for service, name in ((True, "ikasan-config-service"), (False, "ikasan-simple")):
            root = self.root / name / "unpacked/module"
            root.mkdir(parents=True, exist_ok=True)
            env = {"JAVA_HOME": "selected-jdk"}

            @contextlib.contextmanager
            def launcher(script, directory, options, stream, timeout):
                self.assertEqual(name + (".bat" if os.name == "nt" else ".sh"), script)
                self.assertEqual(root, directory)
                self.assertEqual("127.0.0.1", options["SERVER_ADDRESS"])
                self.assertEqual("1234", options["SERVER_PORT"])
                self.assertEqual("selected-jdk", options["JAVA_HOME"])
                self.assertEqual(15, timeout)
                stream.write(b'{"operation":"start","type":"Module","pid":123,"running":true}\n')
                stream.flush()
                try:
                    yield lambda pid: pid == 123
                finally:
                    cleaned.append(script)

            cleaned = []
            with (self.subTest(service=service), patch.object(shell, "_posix_shell", launcher),
                  patch.object(shell, "_windows_shell", launcher)):
                if any(char.isspace() for char in str(root)):
                    self.skipTest("Shell scripts require a path without spaces")
                with self.assertRaisesRegex(ValueError, "failed check"):
                    with shell.launch(root, env, "java", 1234, 15, service) as process:
                        self.assertIsNone(process.poll())
                        raise ValueError("failed check")
                self.assertEqual(1, len(cleaned))

    def test_shell_result_distinguishes_launch_from_later_failure(self):
        report = runner.Report(self.root, "runtime")
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            report.stage("startup")
            report.data["shellLaunch"] = "RUNNING"
            report.stage("firstDelivery")
            report.stop("FAIL", "bad delivery")
        self.assertEqual("PASS", report.data["shellLaunch"])
        self.assertEqual("FAIL", report.data["stages"]["firstDelivery"])
        self.assertEqual("NOT_RUN", report.data["deploymentPipeline"])
