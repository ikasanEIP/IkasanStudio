"""Project Maven defaults and opt-in adoption of existing authoring kit projects."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import shutil
import tempfile
import unittest
import xml.etree.ElementTree as ET

from content import configure_maven as setup


class MavenDefaultsTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="pack workspace ")
        self.addCleanup(folder.cleanup)
        self.kit = Path(folder.name) / "Meta-Data-Authoring-Kit"
        self.pack = self.kit.parent / "team pack"
        self.pack.mkdir()
        self.pom = self.pack / "pom.xml"
        self.config = self.pack / ".mvn/maven.config"
        self.original = (b'<project xmlns="http://maven.apache.org/POM/4.0.0">\r\n'
                         b'  <!-- Keep this comment and the </plugins> literal. -->\r\n'
                         b'  <build><pluginManagement><plugins/></pluginManagement>\r\n'
                         b'    <plugins><plugin><artifactId>own-plugin</artifactId></plugin></plugins>\r\n'
                         b'  </build>\r\n</project>\r\n')
        self.pom.write_bytes(self.original)
        self.manifest = self.pack / "src/main/resources/studio/metapack/Example/metapack.json"
        self.manifest.parent.mkdir(parents=True)
        self.repo = self.kit / "dependency-repository"
        for name in ("studio-generator", "studio-test-kit", "studio-pack-v4"):
            folder = self.repo / "org/ikasan/studio" / name / "1-SNAPSHOT"
            folder.mkdir(parents=True)
            for ext in ("jar", "pom"):
                (folder / f"{name}-1-SNAPSHOT.{ext}").write_bytes(name.encode())
            (folder / f"{name}-1-SNAPSHOT-sources.jar").write_bytes(b"sources")
        self.inventory = {p.relative_to(self.kit).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                          for p in self.repo.rglob("*") if p.is_file()}
        (self.kit / "inventory.json").write_text(json.dumps({"files": self.inventory}))
        self.work = self.kit / setup.WORK
        shutil.copytree(self.repo, self.work)
        self.target("5.1.0")

    def target(self, version):
        meta = json.dumps({"ikasanVersion": version, "generatorApiVersion": 8})
        self.manifest.write_text(meta)
        (self.kit / "build-receipt.json").write_text(meta)

    def configure(self, apply=True):
        with contextlib.redirect_stdout(io.StringIO()) as output:
            setup.configure(self.kit, self.pack, apply)
        return output.getvalue()

    def test_preview_and_reapply_preserve_identity_custom_xml_and_line_endings(self):
        self.assertIn("Preview only", self.configure(False))
        self.assertEqual(self.original, self.pom.read_bytes())
        self.assertFalse(self.config.exists())
        manifest = self.manifest.read_bytes()
        self.configure()
        self.assertEqual(manifest, self.manifest.read_bytes())
        text = self.pom.read_bytes()
        self.assertIn(b"<!-- Keep this comment", text)
        self.assertNotIn(b"\n", text.replace(b"\r\n", b""))
        plugin = ET.parse(self.pom).find("./{*}build/{*}plugins/{*}plugin[{*}artifactId='maven-enforcer-plugin']")
        self.assertEqual("validate", plugin.findtext(".//{*}phase"))
        self.assertEqual("true", plugin.findtext(".//{*}failFast"))
        self.assertEqual(4, len(plugin.findall(".//{*}requireProperty")))
        self.assertEqual(4, len(plugin.findall(".//{*}requireFileChecksum")))
        config = self.config.read_text()
        self.assertIn("-Dmaven.repo.local=../Meta-Data-Authoring-Kit/work/maven-repository\n", config)
        self.assertNotIn(str(self.kit.parent), config)
        self.assertNotIn("studio-pack-v4", config)
        self.assertIn(setup.TIMESTAMP, config)
        self.assertIn("already match", self.configure())
        self.assertEqual(text, self.pom.read_bytes())

    def test_moving_the_starter_only_changes_its_repository_path(self):
        starter = self.kit / "starter"
        shutil.copytree(self.pack, starter)
        edits = setup.maven_files(self.kit, starter, True)
        for path, (_, after) in edits.items():
            path.parent.mkdir(exist_ok=True)
            path.write_bytes(after.encode())
        before = (starter / ".mvn/maven.config").read_text()
        self.assertIn("-Dmaven.repo.local=../work/maven-repository", before)
        shutil.copytree(starter, self.pack, dirs_exist_ok=True)
        self.configure()
        self.assertEqual((starter / "pom.xml").read_bytes(), self.pom.read_bytes())
        self.assertEqual(before.replace("../work/", "../Meta-Data-Authoring-Kit/work/"), self.config.read_text())

    def test_v4_guards_the_pack_module_before_resource_assembly(self):
        self.target("4.1.6")
        module = self.pack / "example-pack"
        module.mkdir()
        (self.pack / "src").rename(module / "src")
        child = module / "pom.xml"
        child.write_text("<project><build></build></project>")
        self.configure()
        self.assertIn("studio-pack-v4.jar.sha256", self.config.read_text())
        self.assertEqual(6, len(ET.parse(child).findall(".//{*}requireFileChecksum")))
        self.assertEqual(self.original, self.pom.read_bytes())

    def test_rejects_existing_custom_maven_options_or_enforcer_without_partial_edits(self):
        self.config.parent.mkdir()
        self.config.write_text("-T2\n")
        with self.assertRaisesRegex(ValueError, "custom options"):
            self.configure()
        self.assertEqual(self.original, self.pom.read_bytes())
        self.assertEqual("-T2\n", self.config.read_text())
        self.config.unlink()
        custom = self.original.replace(b"own-plugin", b"maven-enforcer-plugin")
        self.pom.write_bytes(custom)
        with self.assertRaisesRegex(ValueError, "Existing Maven Enforcer"):
            self.configure()
        self.assertEqual(custom, self.pom.read_bytes())
        self.assertFalse(self.config.exists())

    def test_tampered_or_unprepared_cache_cannot_be_pinned(self):
        jar = next(self.work.rglob("studio-generator-1-SNAPSHOT.jar"))
        jar.write_bytes(b"stale")
        with self.assertRaisesRegex(ValueError, "prepare_kit.py"):
            self.configure()
        (self.repo / jar.relative_to(self.work)).write_bytes(b"stale")
        with self.assertRaisesRegex(ValueError, "prepare_kit.py"):
            self.configure()
        self.assertFalse(self.config.exists())
        self.assertEqual(self.original, self.pom.read_bytes())

    def test_approved_new_tooling_needs_explicit_refresh_and_changes_only_the_pin(self):
        self.configure()
        original_pom = self.pom.read_bytes()
        before = self.config.read_text()
        jar = next(self.repo.rglob("studio-generator-1-SNAPSHOT.jar"))
        jar.write_bytes(b"next generator")
        shutil.copyfile(jar, self.work / jar.relative_to(self.repo))
        digest = hashlib.sha256(jar.read_bytes()).hexdigest()
        self.inventory[jar.relative_to(self.kit).as_posix()] = digest
        (self.kit / "inventory.json").write_text(json.dumps({"files": self.inventory}))
        self.assertIn(digest, self.configure(False))
        self.assertEqual(before, self.config.read_text())
        self.configure()
        self.assertEqual(original_pom, self.pom.read_bytes())
        self.assertEqual(before.replace(hashlib.sha256(b"studio-generator").hexdigest(), digest, 1),
                         self.config.read_text())

    def test_cannot_redirect_changes_to_another_project(self):
        external = self.pack.parent / "outside"
        external.mkdir()
        try:
            self.config.parent.symlink_to(external, target_is_directory=True)
        except OSError:
            self.skipTest("Directory symlinks unavailable")
        with self.assertRaisesRegex(ValueError, "linked Maven files"):
            self.configure()
        self.assertEqual([], list(external.iterdir()))
        self.assertEqual(self.original, self.pom.read_bytes())

    def test_wrong_kit_or_unportable_location_requires_review(self):
        manifest = self.manifest.read_text()
        for wrong in (manifest.replace("5.1.0", "4.1.6"), manifest.replace("8", "6")):
            self.manifest.write_text(wrong)
            with self.assertRaisesRegex(ValueError, "must match"):
                self.configure()
        self.manifest.write_text(manifest)
        self.kit = self.kit.rename(self.kit.parent / "kit with spaces")
        with self.assertRaisesRegex(ValueError, "sibling folders"):
            self.configure()
        self.assertFalse(self.config.exists())
        self.assertEqual(self.original, self.pom.read_bytes())
