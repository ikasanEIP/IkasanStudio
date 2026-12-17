import contextlib
import hashlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

with patch.object(sys, "path", [str(Path(__file__).resolve().parent / "content"), *sys.path]):
    import verify_application as runner
    from acceptance import distribution, runtime


def jar(files):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as archive:
        for name, content in files.items():
            archive.writestr(name, content)
    return buf.getvalue()


class DistributionTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.project = dict(profile="IKASAN_SHELL_CONFIG_SERVICE", artifactId="module", deployment="orders",
                            version="1", ikasanVersion="5.1.0", independentH2=False, migrationTools=True,
                            shellNeedsCrypto=True)
        self.outer = {path: b"data" for path in (
            "ikasan-simple.sh", "ikasan-simple.bat", "ikasan-config-service.sh", "ikasan-config-service.bat",
            "config-service-env.sh", "config-service-env.bat", "lib/ikasan-shell-5.1.0.jar",
            "lib/migration/h2.jar", "lib/migration/liquibase-changelog-contents.sql",
            "lib/shell/spring-security-crypto.jar")}
        self.boot = {"META-INF/MANIFEST.MF": "Start-Class: org.ikasan.studio.boot.Application\n",
                     "BOOT-INF/classes/config/application.properties":
                         "spring.application.name=orders\nspring.config.import=configserver:\n",
                     "BOOT-INF/lib/spring-cloud-config-client-5.jar": b"client",
                     "BOOT-INF/lib/support-0.1.jar": b"support"}
        self.app = {"org/ikasan/studio/boot/Application.class": b"app"}

    def inspect(self, required=(), executable=True):
        target = self.root / "distribution/target"
        target.mkdir(parents=True, exist_ok=True)
        self.boot["BOOT-INF/lib/module-jar-1.jar"] = jar(self.app)
        self.outer["lib/orders-1.jar"] = jar(self.boot)
        with zipfile.ZipFile(target / "orders-distribution-1.zip", "w") as archive:
            for name, data in self.outer.items():
                entry = zipfile.ZipInfo("orders-1/" + name)
                entry.external_attr = (0o755 if executable else 0o644) << 16
                archive.writestr(entry, data)
        return distribution.inspect_distribution(self.root, self.project, required)

    def test_evidence_distinguishes_maven_coordinates_from_deployment_name_and_hashes_runtime_jar(self):
        evidence = self.inspect(["support-0.1.jar"])
        self.assertEqual("module-distribution", evidence["mavenArtifactId"])
        self.assertEqual("orders-distribution-1.zip", evidence["filename"])
        self.assertIsNone(evidence["classifier"])
        self.assertEqual(hashlib.sha256(b"support").hexdigest(), evidence["requiredLibrarySha256"]["support-0.1.jar"])
        with self.assertRaisesRegex(ValueError, "runtime dependency"):
            self.inspect(["support-0.2.jar"])

    def test_rejects_missing_tooling_launch_permissions_and_wrong_bootstrap(self):
        with self.assertRaisesRegex(ValueError, "execute permission"):
            self.inspect(executable=False)
        self.project["migrationTools"] = False
        with self.assertRaisesRegex(ValueError, "Migration"):
            self.inspect()
        self.project["migrationTools"] = True
        self.boot["BOOT-INF/classes/config/application.properties"] = "spring.application.name=wrong"
        with self.assertRaisesRegex(ValueError, "bootstrap"):
            self.inspect()

    def test_rejects_private_settings_in_each_layer_and_unsafe_paths_before_extraction(self):
        for layer, name in ((self.app, "other-override.properties"), (self.boot, "BOOT-INF/classes/studio-local.properties"),
                            (self.outer, "config/local/settings.properties")):
            layer[name] = "sensitive"
            with self.assertRaisesRegex(ValueError, "Local or test settings"):
                self.inspect()
            del layer[name]
        for name in ("../bad", "dir\\bad", "dir/nul.txt", "dir./bad", "C:/bad", "IKASAN-SIMPLE.sh"):
            self.outer[name] = "bad"
            with self.assertRaises(ValueError):
                self.inspect()
            del self.outer[name]


class LifecycleTests(unittest.TestCase):
    def test_file_probe_rejects_bad_binding_payload_and_producer_recreation(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            probe = runtime.FileProbe(root, 10000)
            with patch.object(runtime.uuid, "uuid4", return_value=Mock(hex="message")):
                for phase, receipt, failure in (("first", "bound\none\nmessage", None),
                                               ("wrong", "bound\none\nother", "payload mismatch"),
                                               ("unbound", "missing\none\nmessage", "did not bind"),
                                               ("later", "bound\ntwo\nmessage", "instance changed")):
                    (root / "receipts" / (phase + ".txt")).write_text(receipt)
                    if failure:
                        with self.assertRaisesRegex(ValueError, failure):
                            probe.deliver(phase, 1, lambda: None)
                    else:
                        probe.deliver(phase, 1, lambda: None)

    def test_failed_probe_stops_the_launched_jvm_and_modified_archive_prevents_launch(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            archive = root / "distribution.zip"
            archive.write_bytes(jar({"orders/lib/app.jar": b"app"}))
            details = dict(root="orders", classifier=None, application="lib/app.jar",
                           sha256=distribution.sha256(archive))
            args = runner.arguments(["--runtime", "--output", folder])
            with (patch.object(runtime.subprocess, "Popen") as launch,
                  patch.object(runtime, "exercise", side_effect=ValueError("failed delivery"))):
                process = launch.return_value
                process.poll.return_value = None
                with self.assertRaisesRegex(ValueError, "failed delivery"):
                    runtime.run_application(root, archive, details, "java", {}, args, Mock())
                process.terminate.assert_called_once()
                process.wait.assert_called_once()
                archive.write_bytes(b"changed")
                with self.assertRaisesRegex(ValueError, "ZIP has changed"):
                    runtime.run_application(root, archive, details, "java", {}, args, Mock())
                launch.assert_called_once()

    def test_public_in_memory_fixture_keeps_existing_spring_exclusions(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            settings = root / "generated/src/main/resources/application.properties"
            settings.parent.mkdir(parents=True)
            settings.write_text("datasource.url=jdbc:h2:mem:example\nspring.autoconfigure.exclude=one,two\n")
            shared = root / "shared.properties"
            runner.developer_files(runner.arguments(["--output", folder]), root, shared)
            self.assertIn("spring.autoconfigure.exclude=one,two,org.ikasan.backup.IkasanBackupAutoConfiguration",
                          shared.read_text())
            self.assertIn("acceptance.marker=bound", shared.read_text())

    def test_readiness_must_hold_while_idle_and_after_each_delivery(self):
        process = Mock()
        process.poll.return_value = None
        probe = Mock()
        probe.ready.side_effect = [True, True, False]
        stages = []
        with patch.object(runtime.time, "sleep"), self.assertRaisesRegex(ValueError, "lost readiness"):
            runtime.exercise(process, probe, 2, 1, stages.append)
        self.assertEqual(["firstDelivery", "idleReadiness"], stages)
        self.assertEqual(1, probe.deliver.call_count)
        process.poll.return_value = 0
        with self.assertRaisesRegex(ValueError, "exited"):
            runtime.exercise(process, probe, 2, 1, stages.append)

    def test_probe_must_verify_binding_instance_and_received_correlation(self):
        probe = runtime.ExternalProbe(Path(__file__), Path.cwd(), 1234, 3)
        status = dict(ready=True, instance="a", configurationVerified=True)
        with patch.object(probe, "call", side_effect=[dict(status, configurationVerified=False), status,
                                                     dict(status, instance="b"), dict(delivered=True)]):
            with self.assertRaisesRegex(ValueError, "configuration"):
                probe.ready()
            self.assertTrue(probe.ready())
            with self.assertRaisesRegex(ValueError, "instance changed"):
                probe.ready()
            with self.assertRaisesRegex(ValueError, "correlated"):
                probe.deliver("later", 3, lambda: None)

    def test_probe_runs_as_child_in_unpacked_directory_with_a_distinct_token_per_delivery(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            script = root / "test probe.py"
            script.write_text("""
import json, os, sys
if sys.argv[1] == 'ready':
    print(json.dumps(dict(ready=True, instance='one', configurationVerified=True)))
else:
    token = os.environ['STUDIO_TOKEN']
    with open(sys.argv[1], 'w') as f:
        f.write(token)
    print(json.dumps(dict(correlation=token, delivered=True)))
""", encoding="utf-8")
            probe = runtime.ExternalProbe(script, root, 1234, 3)
            process = Mock()
            process.poll.return_value = None
            stages = []
            runtime.exercise(process, probe, 3, 1, stages.append)
            self.assertEqual(["firstDelivery", "idleReadiness", "laterDelivery"], stages)
            self.assertNotEqual((root / "first").read_text(), (root / "later").read_text())

    def test_report_retains_completed_work_and_never_claims_skipped_checks(self):
        with (tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()),
              contextlib.redirect_stderr(io.StringIO())):
            root = Path(folder)
            out = root / "new"
            project = dict(profile="IKASAN_SHELL_CONFIG_SERVICE")
            with (patch.object(runner, "generate", return_value=(root, project)),
                  patch.object(runner, "build", return_value=("java", {})),
                  patch.object(runner, "inspect_distribution", return_value={"filename": "app.zip"}),
                  patch.object(runner, "run_application") as start):
                self.assertEqual(2, runner.main(["--runtime", "--output", str(out)]))
                stages = json.loads((out / "report.json").read_text())["stages"]
                self.assertEqual("INCOMPLETE", stages["startup"])
                self.assertEqual("PASS", stages["distribution"])
                self.assertEqual("NOT_RUN", stages["laterDelivery"])
                self.assertEqual(2, runner.main(["--generate-only", "--output", str(out)]))
                self.assertEqual(stages, json.loads((out / "report.json").read_text())["stages"])
                start.assert_not_called()
                project["profile"] = "IKASAN_SHELL"
                self.assertEqual(2, runner.main(["--runtime", "--model", "example.json", "--output", str(root / "private")]))
                start.assert_not_called()
                start.side_effect = ValueError("Startup failed")
                self.assertEqual(1, runner.main(["--runtime", "--output", str(root / "failure")]))
                report = json.loads((root / "failure/report.json").read_text())
                self.assertEqual("FAIL", report["stages"]["startup"])
                self.assertEqual("NOT_RUN", report["stages"]["firstDelivery"])
                self.assertEqual("NOT_RUN", report["deploymentPipeline"])

    def test_supplied_main_excludes_test_tree_and_rejects_file_collisions(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            main = root / "src/main"
            (main / "java").mkdir(parents=True)
            (main / "java/Test.java").write_text("original")
            (root / "src/test").mkdir()
            (root / "src/test/private").write_text("secret")
            args = runner.arguments(["--output", str(root / "work"), "--model", "model", "--sources", str(main)])
            runner.developer_files(args, args.output, None)
            java = args.output / "jar/src/main/java/Test.java"
            self.assertEqual("original", java.read_text())
            self.assertFalse((args.output / "jar/src/test").exists())
            java.write_text("edited")
            with self.assertRaisesRegex(ValueError, "conflicts"):
                runner.developer_files(args, args.output, None)
            self.assertEqual("edited", java.read_text())
