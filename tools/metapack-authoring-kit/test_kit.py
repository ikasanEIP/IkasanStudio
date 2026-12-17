import hashlib
import importlib.util
import json
from pathlib import Path
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import patch
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent


def module(name):
    spec = importlib.util.spec_from_file_location(name, HERE / (name + ".py"))
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


builder = module("build_kit")
verifier = module("verify")
preparer = module("../../downloads/prepare_kit")


class KitTests(unittest.TestCase):
    @patch.dict("os.environ", {"SOURCE_DATE_EPOCH": "1735689600"})
    def test_repository_install_times_and_download_order_do_not_change_kit_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            outputs = []
            for run, stamp in enumerate(("20250612121517", "20250612121625")):
                root = Path(directory) / str(run) / "kit"
                repo = root / "dependency-repository"
                repo.mkdir(parents=True)
                marker = repo / "_remote.repositories"
                entries = ["lib.jar>mirror=", "lib.pom>mirror="]
                if run:
                    entries.reverse()
                marker.write_text("#" + stamp + "\n" + "\n".join(entries))
                xml = repo / "maven-metadata-local.xml"
                xml.write_text(f"<metadata><lastUpdated>{stamp}</lastUpdated><updated>{stamp}</updated></metadata>")
                (repo / "lib.pom").write_bytes(b"unchanged pom")
                (repo / "lib.jar").write_bytes(b"unchanged jar")
                builder.mark_repository_portable(repo)
                self.assertEqual(2, xml.read_text().count("20250101000000"))
                self.assertEqual(b"unchanged pom", (repo / "lib.pom").read_bytes())
                self.assertEqual(b"unchanged jar", (repo / "lib.jar").read_bytes())
                before = builder.inventory(root)
                builder.mark_repository_portable(repo)
                self.assertEqual(before, builder.inventory(root))
                archive = root.with_suffix(".zip")
                builder.archive_kit(root, archive)
                outputs.append(archive.read_bytes())
            self.assertEqual(outputs[0], outputs[1])

    def test_tool_preflight_checks_maven_and_java_independently(self):
        verifier.validate_tools("Apache Maven 3.8.6\nJava version: 17.0.12, vendor: Example")
        verifier.validate_tools("Apache Maven 3.9.9\nJava version: 17.0.1, vendor: Example")
        for version in ("Apache Maven 3.6.3\nJava version: 17.0.12, vendor: Example",
                        "Apache Maven 4.0.0\nJava version: 17.0.12, vendor: Example",
                        "Apache Maven 3.8.6\nJava version: 21.0.1, vendor: Example"):
            with self.assertRaises(ValueError):
                verifier.validate_tools(version)

    def test_inventory_detects_tampering_and_missing_files(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / "public.txt"
            path.write_text("public example")
            inventory = {"files": {"public.txt": hashlib.sha256(path.read_bytes()).hexdigest()}}
            (root / "inventory.json").write_text(json.dumps(inventory))
            verifier.verify_inventory(root)
            path.write_text("changed")
            with self.assertRaisesRegex(ValueError, "Missing or changed"):
                verifier.verify_inventory(root)
            path.unlink()
            with self.assertRaisesRegex(ValueError, "Missing or changed"):
                verifier.verify_inventory(root)

    def test_inventory_rejects_escaping_paths(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for path in ("../outside", str(root.parent / "absolute")):
                with self.assertRaisesRegex(ValueError, "escapes"):
                    verifier.checked_path(root, path)

    def test_mirror_serves_only_requested_artifacts_and_blocks_settings_and_traversal(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "selected.pom").write_bytes(b"<project/>")
            (root / "unused-private.jar").write_bytes(b"not selected")
            (root / "settings.xml").write_text("synthetic forbidden settings")
            with builder.ArtifactMirror(root) as mirror:
                base = "http://127.0.0.1:" + str(mirror.server.server_port)
                with urllib.request.urlopen(base + "/selected.pom") as response:
                    self.assertEqual(b"<project/>", response.read())
                for path in ("settings.xml", "%2e%2e/outside.pom"):
                    with self.assertRaises(urllib.error.HTTPError):
                        urllib.request.urlopen(base + "/" + path)
                self.assertEqual({"selected.pom"}, mirror.requests)

    def test_gradle_cache_fallback_matches_only_requested_artifact(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            maven = root / "maven"
            gradle = root / "gradle"
            artifact = gradle / "com.example" / "lib" / "2" / "hash" / "lib-2.jar"
            artifact.parent.mkdir(parents=True)
            artifact.write_bytes(b"public artifact")
            with builder.ArtifactMirror(maven, gradle) as mirror:
                base = "http://127.0.0.1:" + str(mirror.server.server_port)
                relative = "/com/example/lib/2/lib-2.jar"
                with urllib.request.urlopen(base + relative) as response:
                    self.assertEqual(artifact.read_bytes(), response.read())
                with urllib.request.urlopen(base + relative + ".sha1") as response:
                    self.assertEqual(hashlib.sha1(artifact.read_bytes()).hexdigest(), response.read().decode())
                self.assertIsNone(mirror.cached_file("com/example/lib/1/lib-1.jar"))

    def test_portable_repository_retains_mirror_provenance_and_marks_only_artifacts(self):
        with tempfile.TemporaryDirectory() as directory:
            repository = Path(directory)
            version = repository / "com/example/lib/1"
            version.mkdir(parents=True)
            metadata = version / "_remote.repositories"
            metadata.write_text("lib-1.jar>vdi-kit=\n")
            (version / "lib-1.jar").write_bytes(b"artifact")
            (version / "lib-1.pom").write_bytes(b"pom")
            (version / "lib-1.jar.sha1").write_bytes(b"checksum")
            builder.mark_repository_portable(repository)
            builder.mark_repository_portable(repository)
            self.assertEqual(["lib-1.jar>vdi-kit=", "lib-1.jar>=", "lib-1.pom>="], metadata.read_text().splitlines())

    def test_v4_starter_selects_configuration_service_from_the_current_pack(self):
        with tempfile.TemporaryDirectory() as directory:
            destination = Path(directory) / "starter"
            builder.prepare_starter(destination)
            project = destination / "example-pack"
            manifest = json.loads((project / "src/main/resources/studio/metapack/SharedIkasan4/metapack.json").read_text())
            baseline = json.loads((builder.ROOT / "src/main/resources/studio/metapack/V4.1.6/metapack.json").read_text())
            self.assertEqual("IKASAN_SHELL_CONFIG_SERVICE", manifest["distribution"]["defaultProfile"])
            pom = ET.parse(project / "pom.xml")
            artifact = pom.find(".//{*}artifactItem[{*}artifactId='studio-pack-v4']")
            self.assertIsNotNone(artifact)
            self.assertEqual(baseline["packVersion"], artifact.findtext("{*}version"))

    def test_offline_layout_guidance_links_to_the_shipped_manuals_for_both_starters(self):
        for v5 in (False, True):
            with self.subTest(v5=v5), tempfile.TemporaryDirectory() as directory:
                kit = Path(directory)
                builder.copy_reference_docs(kit, v5)
                manuals = kit / "reference"
                guide = (manuals / "METAPACK.md").read_text(encoding="utf-8")
                self.assertIn("](MetaPackCopilotGuide.md)", guide)
                handover = (manuals / "CustomMetaPackHandover.md").read_text(encoding="utf-8")
                self.assertIn("](MetaPackCopilotGuide.md)", handover)
                self.assertIn("](MetaPackCopilotGuide.md#existing-pack-repositories)", handover)
                self.assertIn("](MetaPackTeamHandoverTemplate.md)", handover)
                self.assertIn("](../docs/MAVEN_SETUP.md)", handover)
                template = "MetaPackTeamHandoverTemplate.md"
                self.assertEqual((builder.ROOT / "docs" / template).read_text(encoding="utf-8"),
                                 (manuals / template).read_text(encoding="utf-8"))
                copilot = (manuals / "MetaPackCopilotGuide.md").read_text(encoding="utf-8")
                self.assertIn("](CustomMetaPackHandover.md#join-an-existing-pack)", copilot)
                self.assertIn("](../docs/APPLICATION_ACCEPTANCE.md)", copilot)
                self.assertIn("](../docs/MAVEN_SETUP.md)", copilot)
                self.assertIn("](../docs/APPLICATION_ACCEPTANCE.md)", handover)
                self.assertIn("](METAPACK.md#distribution-profiles-generator-api-8)", copilot)
                self.assertIn("](METAPACK_COMPLIANCE.md)", copilot)
                self.assertIn("](ExistingModuleAdoption.md)", copilot)
                self.assertIn("](ProjectLayout.md)", guide)
                self.assertIn("](ExistingModuleAdoption.md)", guide)
                self.assertIn("](../schemas/)", guide)
                self.assertTrue((kit / "schemas/component.schema.json").is_file())
                for name in ("ExistingModuleAdoption", "SourceAssistedModuleImport", "ProjectFilesAndRecovery"):
                    self.assertTrue((manuals / (name + ".md")).is_file())
                layout = (manuals / "ProjectLayout.md").read_text(encoding="utf-8")
                self.assertIn("](METAPACK.md#distribution-profiles-generator-api-8)", layout)
                example = (manuals / "ExampleMetaPack.md").read_text(encoding="utf-8")
                self.assertIn("](../starter/README.md)", example)
                self.assertIn("](../starter/AGENTS.md#verify-the-application-layout)", example)
                # Literal component help examples are instructions for authors, not kit links.
                help_text = (manuals / "ComponentDocumentation.md").read_text(encoding="utf-8")
                self.assertIn("`[More details](Details.md)`", help_text)

    def test_both_starters_direct_copilot_to_the_checkout_and_offline_manuals(self):
        for content, prepare in (("content", builder.prepare_starter), ("content-v5", builder.prepare_v5_starter)):
            with self.subTest(content=content), tempfile.TemporaryDirectory() as directory:
                starter = Path(directory) / "starter"
                prepare(starter)
                instructions = (starter / "AGENTS.md").read_text(encoding="utf-8")
                copilot = Path(".github/copilot-instructions.md")
                self.assertIn("../AGENTS.md", (starter / copilot).read_text(encoding="utf-8"))
                # The offline kit replaces the Maven example's Copilot instructions.
                offline = (HERE / content / copilot).read_text(encoding="utf-8")
                self.assertIn("AGENTS.md", offline)
                readme = (HERE / content / "README.md").read_text(encoding="utf-8")
                self.assertIn("](reference/MetaPackTeamHandoverTemplate.md)", readme)
                for entry in (instructions, offline, readme):
                    self.assertIn("HANDOVER.md", entry)
                self.assertIn("mvn clean verify", offline)
                self.assertIn("mvn clean package", offline)
                self.assertIn("mvn clean package", readme)
                for manual in ("MetaPackCopilotGuide.md", "CustomMetaPackHandover.md"):
                    self.assertIn("docs/" + manual, instructions)
                    self.assertIn("reference/" + manual, offline)
                self.assertIn("studioCommit", instructions)

    def test_v5_starter_uses_current_baseline_and_distinct_id(self):
        with tempfile.TemporaryDirectory() as directory:
            destination = Path(directory) / "starter"
            revision = builder.prepare_v5_starter(destination)
            official = builder.ROOT / "headless/studio-pack-v5-release/src/main/resources/studio/metapack/V5.1.0"
            pack = destination / "src/main/resources/studio/metapack" / builder.V5_ID
            baseline = json.loads((official / "metapack.json").read_text())
            manifest = json.loads((pack / "metapack.json").read_text())
            self.assertEqual(revision, baseline["packVersion"])
            self.assertEqual(builder.V5_ID, manifest["id"])
            self.assertEqual(8, manifest["generatorApiVersion"])
            self.assertEqual(builder.V5_REVISION, manifest["packVersion"])
            self.assertEqual("IKASAN_SHELL", baseline["distribution"]["defaultProfile"])
            self.assertEqual(dict(baseline["distribution"], defaultProfile="IKASAN_SHELL_CONFIG_SERVICE"),
                             manifest["distribution"])
            self.assertIn("IKASAN_SHELL_CONFIG_SERVICE", manifest["distribution"]["supportedProfiles"])
            self.assertEqual("5.1.0", manifest["ikasanVersion"])
            self.assertEqual("25", manifest["javaVersion"])
            for key in ("compatibilityOverrides", "dependencyManagement", "mavenPlugins"):
                self.assertEqual(baseline[key], manifest[key])
            self.assertEqual({p.relative_to(official) for p in official.rglob("*") if p.is_file()},
                             {p.relative_to(pack) for p in pack.rglob("*") if p.is_file()})
            for template in official.rglob("*.ftl"):
                self.assertEqual(template.read_bytes(), (pack / template.relative_to(official)).read_bytes())
            descriptor = pack / "library/Producer/components/DevNullProducer/component-meta_en_GB.json"
            self.assertEqual("Example", json.loads(descriptor.read_text())["paletteGroup"])
            self.assertFalse((pack.parent / "ExampleIkasan5").exists())

    def test_public_copy_excludes_build_ide_and_python_cache(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "source"
            source.mkdir()
            (source / "pom.xml").write_text("public")
            for name in ("target", ".idea", "__pycache__"):
                (source / name).mkdir()
                (source / name / "excluded").write_text("excluded")
            builder.copy_public_tree(source, root / "result")
            self.assertEqual(["pom.xml"], [p.name for p in (root / "result").iterdir()])

    def test_archive_is_relocatable_and_checksum_inventory_survives_extraction(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            kit = root / "kit"
            kit.mkdir()
            (kit / "public.txt").write_text("example")
            (kit / "inventory.json").write_text(json.dumps({"files": builder.inventory(kit)}))
            archive = root / "kit.zip"
            builder.archive_kit(kit, archive)
            with zipfile.ZipFile(archive) as source:
                source.extractall(root / "path with spaces")
            verifier.verify_inventory(root / "path with spaces/kit")

    def test_starter_keeps_freemarker_literal_and_pins_lifecycle_plugins(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            example = root / "ikasan-studio-ancillary/example-metapack"
            resource = example / "example-pack/src/main/resources/studio/metapack/ExampleIkasan4"
            resource.mkdir(parents=True)
            (example / "pom.xml").write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion></project>')
            template = '<#if value??>${value}</#if>\n'
            (resource / "component.ftl").write_text(template)
            with patch.object(builder, "ROOT", root):
                builder.prepare_starter(root / "starter")
            self.assertEqual(template, (root / "starter/example-pack/src/main/resources/studio/metapack/SharedIkasan4/component.ftl").read_text())
            xml = (root / "starter/pom.xml").read_text()
            for plugin, version in builder.PLUGINS.items():
                self.assertIn(plugin, xml)
                self.assertIn(version, xml)


class GitDownloadTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.downloads = self.root / "downloads"
        self.destination = self.root / "work folder"

    def publish(self, target, api=8):
        v5 = target == "v5"
        kit = self.root / ("ikasan5-metapack-authoring-kit" if v5 else "ikasan-metapack-authoring-kit")
        kit.mkdir()
        (kit / "build-receipt.json").write_text(json.dumps({
            "generatorApiVersion": api, "ikasanVersion": "5.1.0" if v5 else "4.1.6",
            "pluginIncluded": True, "validation": "PASS: offline build"
        }))
        (kit / "starter").mkdir()
        (kit / "starter/pom.xml").write_text("<project/>")
        (kit / "inventory.json").write_text(json.dumps({"files": builder.inventory(kit)}))
        archive = kit.with_suffix(".zip")
        builder.archive_kit(kit, archive)
        directory = self.downloads / ("metapack-authoring-kit-v5" if v5 else "metapack-authoring-kit")
        builder.refresh_downloads(archive, directory, v5)
        return archive, directory

    def test_v4_ordinary_zips_are_disjoint_and_restore_all_original_files(self):
        archive, directory = self.publish("v4")
        parts = sorted(directory.glob("*.zip"))
        self.assertEqual(2, len(parts))
        with zipfile.ZipFile(archive) as original, zipfile.ZipFile(parts[0]) as a, zipfile.ZipFile(parts[1]) as b:
            self.assertTrue(a.namelist() and b.namelist())
            self.assertCountEqual(original.namelist(), a.namelist() + b.namelist())
        sums = directory / "SHA256SUMS.txt"
        sums.write_bytes(sums.read_text().replace("\n", "\r\n").encode())
        preparer.unpack(self.downloads, "v4", self.destination)
        verifier.verify_inventory(self.destination)

    def test_v5_single_zip_is_unchanged_and_existing_work_is_preserved(self):
        archive, directory = self.publish("v5")
        self.assertEqual(archive.read_bytes(), (directory / archive.name).read_bytes())
        preparer.unpack(self.downloads, "v5", self.destination)
        verifier.verify_inventory(self.destination)
        pom = self.destination / "starter/pom.xml"
        pom.write_text("private changes")
        with self.assertRaisesRegex(ValueError, "already exists"):
            preparer.unpack(self.downloads, "v5", self.destination)
        self.assertEqual("private changes", pom.read_text())

    def test_upgrade_verifies_candidate_before_preserving_all_local_work(self):
        self.publish("v5")
        preparer.unpack(self.downloads, "v5", self.destination)
        old = self.destination / "starter/pom.xml"
        old.write_text("team edits")
        (self.destination / "work").mkdir()
        (self.destination / "work/local").write_text("preserve")
        args = SimpleNamespace(target="v5")
        with patch.object(preparer, "verify", return_value=False), self.assertRaisesRegex(ValueError, "unchanged"):
            preparer.upgrade(self.downloads, args, self.destination)
        self.assertEqual("team edits", old.read_text())
        self.assertFalse(list(self.root.glob("*-previous-*")))

        def verify_new(path, _):
            self.assertEqual("team edits", old.read_text())
            self.assertEqual("<project/>", (path / "starter/pom.xml").read_text())
            return True

        with patch.object(preparer, "verify", side_effect=verify_new):
            preparer.upgrade(self.downloads, args, self.destination)
        self.assertEqual("<project/>", old.read_text())
        backup, = self.root.glob("*-previous-*/kit")
        self.assertEqual("team edits", (backup / "starter/pom.xml").read_text())
        self.assertEqual("preserve", (backup / "work/local").read_text())
        self.assertFalse((self.destination / "work/local").exists())

    def test_upgrade_refuses_non_kit_or_different_target_and_rolls_back_failed_switch(self):
        args = SimpleNamespace(target="v4")
        with self.assertRaisesRegex(ValueError, "existing extracted kit"):
            preparer.upgrade(self.downloads, args, self.destination)
        self.publish("v5")
        preparer.unpack(self.downloads, "v5", self.destination)
        with self.assertRaisesRegex(ValueError, "different runtime"):
            preparer.upgrade(self.downloads, args, self.destination)
        original = Path.rename

        def rename(path, dest):
            if path.name == "new" and dest == self.destination:
                raise OSError("locked")
            return original(path, dest)

        (self.destination / "local.txt").write_text("custom")
        with (patch.object(preparer, "verify", return_value=True), patch.object(Path, "rename", rename),
              self.assertRaisesRegex(OSError, "locked")):
            preparer.upgrade(self.downloads, SimpleNamespace(target="v5"), self.destination)
        self.assertEqual("custom", (self.destination / "local.txt").read_text())

    def test_v4_missing_or_corrupt_second_zip_fails_before_extraction(self):
        _, directory = self.publish("v4")
        second = next(directory.glob("*-part2.zip"))
        second.unlink()
        with self.assertRaises(FileNotFoundError):
            preparer.unpack(self.downloads, "v4", self.destination)
        second.write_bytes(b"wrong revision")
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            preparer.unpack(self.downloads, "v4", self.destination)
        self.assertFalse(self.destination.exists())

    def test_stale_api_is_rejected_even_with_matching_checksums(self):
        self.publish("v5", api=6)
        with self.assertRaisesRegex(ValueError, "API 8"):
            preparer.unpack(self.downloads, "v5", self.destination)
        self.assertFalse(self.destination.exists())

    def test_invalid_archive_paths_and_windows_collisions_are_rejected(self):
        archive, directory = self.publish("v5")
        for name in ("../other", "starter/POM.xml", "C:/other", "starter\\other"):
            with self.subTest(name=name):
                with zipfile.ZipFile(archive, "w") as output:
                    output.writestr(archive.stem + "/starter/pom.xml", "original")
                    output.writestr(archive.stem + "/" + name, "unexpected")
                builder.refresh_downloads(archive, directory, True)
                with self.assertRaisesRegex(ValueError, "Unexpected path|Duplicate file"):
                    preparer.unpack(self.downloads, "v5", self.destination)
                self.assertFalse(self.destination.exists())


if __name__ == "__main__":
    unittest.main()
