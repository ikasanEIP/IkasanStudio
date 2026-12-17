#!/usr/bin/env python3
"""Check versions, coordinate a revision change or compare two clean Maven pack builds."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from xml.parsers import expat
import zipfile

VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?")


def read_file(root, path):
    if not path.is_relative_to(root) or path.resolve() != path or not path.is_file():
        raise ValueError(f"Expected an ordinary file inside the pack checkout: {path}")
    return path.read_bytes()


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate JSON key {key}")
        result[key] = value
    return result


def document(data, path):
    try:
        value = json.loads(data, object_pairs_hook=unique_object)
        if not isinstance(value, dict):
            raise ValueError("Expected a JSON object")
        return value
    except ValueError as error:
        raise ValueError(f"{path}: {error}") from error


def json_revision(data, path, key, old, new):
    # Preserve formatting, comments in string values, line endings and unrelated versions.
    expected = document(data, path)
    owner = expected if key == "packVersion" else expected["studio"]
    if owner.get(key) != old:
        raise ValueError(f"{path}: expected {key} {old}, found {owner.get(key)}. Review the existing lock.")
    if old == new:
        return data
    owner[key] = new
    pattern = rb'("' + key.encode() + rb'"\s*:\s*")' + re.escape(old.encode()) + rb'"'
    updated, count = re.subn(pattern, lambda match: match[1] + new.encode() + b'"', data)
    if count != 1 or document(updated, path) != expected:
        raise ValueError(f"Cannot safely update {key} in {path}. Review the file manually.")
    return updated


def pom_revision(data, path, old, new):
    """Locate just project/version, even if a parent or dependency has the same value."""
    parser = expat.ParserCreate(namespace_separator=" ")
    stack, offsets = [], []

    def start(name, attrs):
        stack.append(name.split(" ")[-1])
        if stack == ["project", "version"]:
            offsets.append(data.index(b">", parser.CurrentByteIndex) + 1)

    def end(name):
        if stack == ["project", "version"]:
            offsets.append(parser.CurrentByteIndex)
        stack.pop()

    parser.StartElementHandler = start
    parser.EndElementHandler = end
    parser.Parse(data, True)
    if len(offsets) != 2:
        raise ValueError(f"{path}: expected one explicit project/version. Review the pack POM.")
    begin, finish = offsets
    literal = data[begin:finish]
    if literal.strip() != old.encode():
        raise ValueError(f"{path}: project/version must be the literal packVersion {old}. Review the pack POM.")
    return data[:begin] + literal.replace(old.encode(), new.encode()) + data[finish:]


def pack_files(root, target=None, models=()):
    manifests = [(base, path) for base in (root, root / "example-pack")
                 for path in base.glob("src/main/resources/studio/metapack/*/metapack.json")]
    if len(manifests) != 1:
        raise ValueError("Run from a single pack root or the V4 example reactor with one pack manifest.")
    module, manifest = manifests[0]
    data = read_file(root, manifest)
    meta = document(data, manifest)
    pack_id, old = meta.get("id"), meta.get("packVersion")
    if pack_id != manifest.parent.name:
        raise ValueError(f"Pack ID and directory disagree in {manifest}")
    new = old if target is None else target
    for revision in (old, new):
        if not isinstance(revision, str) or not VERSION.fullmatch(revision):
            raise ValueError("Use a fixed major.minor.patch version with an optional qualifier, e.g. 1.2.3-SNAPSHOT.")
    pom = module / "pom.xml"
    xml = read_file(root, pom)
    files = {pom: (xml, pom_revision(xml, pom, old, new)),
             manifest: (data, json_revision(data, manifest, "packVersion", old, new))}
    explicit = {root / model for model in models}
    acceptance = root / "acceptance"
    fixtures = set(acceptance.glob("*/model.json")) | set(acceptance.glob("model.json")) | explicit
    for path in sorted(fixtures):
        raw = read_file(root, path)
        studio = document(raw, path).get("studio")
        if not isinstance(studio, dict) or studio.get("metaPack") != pack_id or "metaPackRevision" not in studio:
            if path in explicit:
                raise ValueError(f"{path}: expected a locked fixture for {pack_id}.")
            print("Skipped unrelated or unlocked fixture", path.relative_to(root))
            continue
        files[path] = raw, json_revision(raw, path, "metaPackRevision", old, new)
    if old != new:
        for path in (module / "src/test/java").rglob("PackArchiveIT.java"):
            if ("-" + old + ".jar").encode() in read_file(root, path):
                raise ValueError(f"{path} embeds the old JAR filename. Use MetaPackTestKit.packagedJar "
                                 "as shown in the current starter before changing versions.")
    return module, pack_id, old, files


def replace(path, before, after):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as output:
        temporary = Path(output.name)
    try:
        temporary.write_bytes(after)
        shutil.copymode(path, temporary)
        if path.is_symlink() or path.read_bytes() != before:
            raise ValueError(f"{path} changed during the operation. Review your working tree.")
        os.replace(temporary, path)
    finally:
        temporary.unlink(missing_ok=True)


def apply_changes(changes):
    written = []
    try:
        for path, (before, after) in changes.items():
            replace(path, before, after)
            written.append(path)
    except BaseException:
        for path in reversed(written):
            before, after = changes[path]
            replace(path, after, before)
        raise


def revisions(root, target=None, models=(), apply=False):
    module, pack_id, old, files = pack_files(root, target, models)
    print(f"{pack_id} {old} ({module.name})  Checked {len(files) - 2} fixture lock(s).")
    changes = {path: pair for path, pair in files.items() if pair[0] != pair[1]}
    if not changes:
        print("Versions agree. No files changed.")
        return
    for path in changes:
        print(f"{path.relative_to(root)}  {old} -> {target}")
    if not apply:
        print("Preview only. Review the file list and repeat with --apply.")
        return
    apply_changes(changes)
    print("Updated. Review the diff, then run mvn clean verify and your acceptance tests.")


def packaged_jar(module, pack_id, revision):
    jars = list((module / "target").glob("*.jar"))
    if len(jars) != 1 or jars[0].is_symlink() or not jars[0].is_file():
        raise ValueError(f"Expected one pack JAR in {module / 'target'}, found {len(jars)}.")
    path = jars[0]
    with zipfile.ZipFile(path) as archive:
        name = f"studio/metapack/{pack_id}/metapack.json"
        if archive.namelist().count(name) != 1:
            raise ValueError(f"Missing or duplicate pack manifest for {pack_id} in {path}.")
        meta = document(archive.read(name), path)
        if (meta.get("id"), meta.get("packVersion")) != (pack_id, revision):
            raise ValueError(f"Built JAR does not match {pack_id} {revision}.")
    return path.name, hashlib.sha256(path.read_bytes()).hexdigest()


def reproduce(root, offline=False):
    module, pack_id, revision, files = pack_files(root)
    maven = shutil.which("mvn")
    if not maven:
        raise ValueError("Put Maven 3.x on PATH and use JDK 17.")
    command = [maven, *(["-o"] if offline else []), "clean", "package"]
    results = []
    for attempt in (1, 2):
        subprocess.run(command, cwd=root, check=True)
        for path, (before, _) in files.items():
            if read_file(root, path) != before:
                raise ValueError(f"A build changed {path}. Review your working tree.")
        result = packaged_jar(module, pack_id, revision)
        print(f"Build {attempt}  {result[0]}  SHA-256 {result[1]}", flush=True)
        results.append(result)
    if results[0] != results[1]:
        raise ValueError("Clean package outputs differ. Check timestamps, filtered resources and build inputs "
                         "before installing or changing the revision.")
    print(f"PASS  {pack_id} {revision} produced the same binary twice.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    check = commands.add_parser("check", help="Check the POM, manifest and locked acceptance fixtures.")
    change = commands.add_parser("set-version", help="Preview a coordinated version change.")
    change.add_argument("version", help="Explicit target revision, e.g. 1.2.3-SNAPSHOT.")
    change.add_argument("--apply", action="store_true", help="Write the changes.")
    for command in (check, change):
        command.add_argument("--model", type=Path, action="append", default=[],
                             help="Additional locked test fixture in this checkout. Repeat for more files.")
    repeat = commands.add_parser("reproduce", help="Run two clean packages and compare pack JARs.")
    repeat.add_argument("--offline", action="store_true", help="Use Maven offline mode for both builds.")
    args = parser.parse_args()
    root = Path.cwd().resolve()
    if args.action == "reproduce":
        reproduce(root, args.offline)
    elif args.action == "check":
        revisions(root, models=args.model)
    else:
        revisions(root, args.version, args.model, args.apply)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, expat.ExpatError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        sys.exit("Pack check failed: " + str(error))
