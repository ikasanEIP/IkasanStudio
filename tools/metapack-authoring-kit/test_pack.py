"""Pack version coordination and reproducible package checks."""
from contextlib import redirect_stdout
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from content import pack


class PackTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="pack project ")
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        self.pom = self.root / "pom.xml"
        self.pom.write_bytes(b'<project xmlns="http://maven.apache.org/POM/4.0.0">\r\n'
                             b'<parent><version>1.2.3-SNAPSHOT</version></parent>\r\n'
                             b'<!-- \xcf\x80 --> <version> 1.2.3-SNAPSHOT </version>\r\n'
                             b'<dependencies><dependency><version>1.2.3-SNAPSHOT</version>'
                             b'</dependency></dependencies></project>')
        self.manifest = self.root / "src/main/resources/studio/metapack/Demo/metapack.json"
        self.manifest.parent.mkdir(parents=True)
        self.manifest.write_bytes(b'{"id": "Demo", "packVersion" : "1.2.3-SNAPSHOT"}\r\n')
        self.model = self.root / "acceptance/one/model.json"
        self.model.parent.mkdir(parents=True)
        self.model.write_bytes(b'{"studio":{"metaPack":"Demo","metaPackRevision":"1.2.3-SNAPSHOT"},'
                               b'"value":"1.2.3-SNAPSHOT"}\r\n')
        quiet = redirect_stdout(io.StringIO())
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)

    def snapshot(self):
        return {p: p.read_bytes() for p in self.root.rglob("*") if p.is_file()}

    def test_version_preview_apply_and_reapply_preserve_unrelated_bytes(self):
        additional = self.root / "tests/model.json"
        additional.parent.mkdir()
        additional.write_bytes(self.model.read_bytes())
        other = self.root / "acceptance/model.json"
        other.write_bytes(self.model.read_bytes().replace(b"Demo", b"Another"))
        unlocked = self.root / "acceptance/two/model.json"
        unlocked.parent.mkdir()
        unlocked.write_bytes(b'{"studio":{"metaPack":"Demo"}}')
        live = self.root / "model.json"
        live.write_bytes(self.model.read_bytes())
        before = self.snapshot()
        models = [Path("tests/model.json")]
        pack.revisions(self.root, "2.0.0", models)
        self.assertEqual(self.snapshot(), before)
        pack.revisions(self.root, "2.0.0", models, apply=True)
        expected = before.copy()
        expected[self.pom] = before[self.pom].replace(b" 1.2.3-SNAPSHOT ", b" 2.0.0 ")
        for path in (self.manifest, self.model, additional):
            expected[path] = before[path].replace(b"1.2.3-SNAPSHOT", b"2.0.0", 1)
        self.assertEqual(self.snapshot(), expected)
        with patch.object(pack, "replace") as replace:
            pack.revisions(self.root, models=models)
            pack.revisions(self.root, "2.0.0", models, apply=True)
            replace.assert_not_called()

    def test_v4_reactor_changes_only_the_pack_module(self):
        module = self.root / "example-pack"
        module.mkdir()
        self.pom.rename(module / "pom.xml")
        (self.root / "src").rename(module / "src")
        self.pom.write_bytes(b"<project><version>1.0.0</version></project>")
        pack.revisions(self.root, "1.2.4-rc.1", apply=True)
        self.assertEqual(b"<project><version>1.0.0</version></project>", self.pom.read_bytes())
        self.assertIn(b"1.2.4-rc.1", (module / "pom.xml").read_bytes())
        self.assertIn(b"1.2.4-rc.1", self.model.read_bytes())
        pack.revisions(self.root)

    def test_rejects_ambiguous_or_stale_inputs_before_writing(self):
        original = self.snapshot()
        for path, data, message in (
                (self.model, original[self.model].replace(b"1.2.3", b"1.2.1"), "existing lock"),
                (self.pom, original[self.pom].replace(b"1.2.3-SNAPSHOT", b"${revision}"), "literal"),
                (self.manifest, b'{"id":"Another","id":"Demo"}', "Duplicate JSON key")):
            with self.subTest(path=path):
                path.write_bytes(data)
                before = self.snapshot()
                with self.assertRaisesRegex(ValueError, message):
                    pack.revisions(self.root, "2.0.0", apply=True)
                self.assertEqual(self.snapshot(), before)
                path.write_bytes(original[path])
        for target, models in (("latest", []), ("2.0.0", [Path("../outside.json")]),
                               ("2.0.0", [self.manifest])):
            with self.assertRaises(ValueError):
                pack.revisions(self.root, target, models, apply=True)
        self.assertEqual(self.snapshot(), original)

    def test_detects_test_with_hardcoded_jar_name(self):
        test = self.root / "src/test/java/example/PackArchiveIT.java"
        test.parent.mkdir(parents=True)
        test.write_bytes(b'Path.of("target/demo-1.2.3-SNAPSHOT.jar")')
        with self.assertRaisesRegex(ValueError, "MetaPackTestKit.packagedJar"):
            pack.revisions(self.root, "2.0.0", apply=True)

    def test_rollback_after_a_write_failure(self):
        original = self.snapshot()
        replace = pack.replace

        def fail_on_manifest(path, before, after):
            if path == self.manifest:
                raise OSError("read only")
            replace(path, before, after)

        with patch.object(pack, "replace", side_effect=fail_on_manifest):
            with self.assertRaisesRegex(OSError, "read only"):
                pack.revisions(self.root, "2.0.0", apply=True)
        self.assertEqual(self.snapshot(), original)

    def archive(self, comment=b"", name="demo.jar", manifest=None):
        target = self.root / "target"
        target.mkdir(exist_ok=True)
        with zipfile.ZipFile(target / name, "w") as jar:
            jar.writestr(zipfile.ZipInfo("studio/metapack/Demo/metapack.json"),
                         manifest or self.manifest.read_bytes())
            jar.comment = comment

    @patch.object(pack.shutil, "which", return_value="mvn")
    def test_two_builds_check_the_binary_even_if_manifest_agrees(self, _):
        with patch.object(pack.subprocess, "run", side_effect=lambda *args, **kwargs: self.archive()) as run:
            pack.reproduce(self.root, offline=True)
            self.assertEqual(2, run.call_count)
            run.assert_called_with(["mvn", "-o", "clean", "package"], cwd=self.root, check=True)
        comments = iter((b"first", b"second"))
        with patch.object(pack.subprocess, "run", side_effect=lambda *args, **kwargs: self.archive(next(comments))):
            with self.assertRaisesRegex(ValueError, "outputs differ"):
                pack.reproduce(self.root)

    def test_wrong_or_ambiguous_pack_is_never_accepted(self):
        self.archive(manifest=b'{"id":"Demo","packVersion":"1.2.2"}')
        with self.assertRaisesRegex(ValueError, "does not match"):
            pack.packaged_jar(self.root, "Demo", "1.2.3-SNAPSHOT")
        self.archive(name="other.jar")
        with self.assertRaisesRegex(ValueError, "found 2"):
            pack.packaged_jar(self.root, "Demo", "1.2.3-SNAPSHOT")
