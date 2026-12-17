#!/usr/bin/env python3
"""Preview or apply the prepared kit's Maven defaults to a Studio meta-pack checkout."""
import argparse
import difflib
import hashlib
import json
import os
from pathlib import Path
import re
import sys
from xml.parsers import expat
import xml.etree.ElementTree as ET

WORK = "work/maven-repository"
MARKER = "check-studio-authoring"
TIMESTAMP = "-Dproject.build.outputTimestamp=2025-01-01T00:00:00Z"


def tooling(repository, v5):
    """Select only the Studio binaries and dependency models used to build the pack."""
    names = ["studio-generator", "studio-test-kit"]
    if not v5:
        names.append("studio-pack-v4")
    for name in names:
        candidates = [p for p in (repository / "org/ikasan/studio" / name).glob("*/*.jar")
                      if p.name == f"{name}-{p.parent.name}.jar"]
        if len(candidates) != 1:
            raise ValueError(f"Expected one {name} in the public kit repository. Check the kit version.")
        for suffix in ("jar", "pom"):
            path = candidates[0].with_suffix("." + suffix)
            yield f"{name}.{suffix}.sha256", path.relative_to(repository).as_posix()


def enforcer(files, target):
    rules = []
    for key, path in files:
        filename = path.rsplit("/", 1)[-1]
        rules.append(f"""          <requireProperty>
            <property>{key}</property>
            <regex>[a-f0-9]{{64}}</regex>
            <message>Missing {key}. Run Maven from the pack root with its tracked .mvn/maven.config.</message>
            <regexMessage>Invalid {key}. Restore the reviewed .mvn/maven.config for this pack.</regexMessage>
          </requireProperty>
          <requireFileChecksum>
            <file>${{settings.localRepository}}/{path}</file>
            <type>sha256</type>
            <checksum>${{{key}}}</checksum>
            <message>Wrong {filename}. Check .mvn/maven.config and prepare the matching {target} Studio authoring kit.</message>
            <nonexistentFileMessage>Missing {filename}. Run downloads/prepare_kit.py {target} for the kit in .mvn/maven.config.</nonexistentFileMessage>
          </requireFileChecksum>""")
    checks = "\n".join(rules)
    return f"""<plugin>
  <artifactId>maven-enforcer-plugin</artifactId>
  <version>3.6.2</version>
  <executions>
    <execution>
      <id>{MARKER}</id>
      <phase>validate</phase>
      <goals><goal>enforce</goal></goals>
      <configuration>
        <failFast>true</failFast>
        <rules>
          <requireJavaVersion>
            <version>[17,18)</version>
            <message>Set JAVA_HOME and PATH to JDK 17 for meta-pack builds. Check mvn -version.</message>
          </requireJavaVersion>
          <requireMavenVersion>
            <version>[3.8.6,4)</version>
            <message>Use Maven 3.8.6 or newer Maven 3.x for the Studio authoring kit.</message>
          </requireMavenVersion>
{checks}
        </rules>
      </configuration>
    </execution>
  </executions>
</plugin>"""


def guarded_pom(original, plugin):
    """Insert a single plugin without serialising the team's POM or losing comments."""
    project = ET.fromstring(original)
    if project.tag.split("}")[-1] != "project":
        raise ValueError("Expected a Maven project in pom.xml.")
    existing = project.findall("./{*}build/{*}plugins/{*}plugin[{*}artifactId='maven-enforcer-plugin']")
    if existing:
        def signature(node):
            return node.tag.split("}")[-1], (node.text or "").strip(), [signature(child) for child in node]
        if len(existing) == 1 and signature(existing[0]) == signature(ET.fromstring(plugin)):
            return original
        raise ValueError("Existing Maven Enforcer configuration. Review the starter's check-studio-authoring "
                         "execution and Maven defaults and merge them manually.")

    # Locate the exact closing tag, excluding profiles, pluginManagement and comments.
    path = ["project"]
    for child in ("build", "plugins"):
        if project.find("./" + "/".join("{*}" + name for name in path[1:] + [child])) is None:
            break
        path.append(child)
    data = original.encode("utf-8")
    parser = expat.ParserCreate()
    stack, positions = [], []

    def close(name):
        if stack == path:
            positions.append(parser.CurrentByteIndex)
        stack.pop()

    parser.StartElementHandler = lambda name, attrs: stack.append(name)
    parser.EndElementHandler = close
    parser.Parse(data, True)
    if len(positions) != 1 or not data[positions[0]:].startswith(b"</" + path[-1].encode()):
        raise ValueError("Cannot safely insert the Maven checks. Use explicit build/plugins tags in pom.xml.")
    indent = "  " * len(path)
    for name in reversed(["project", "build", "plugins"][len(path):]):
        plugin = f"<{name}>\n" + "\n".join("  " + line for line in plugin.splitlines()) + f"\n</{name}>"
    prefix = data[:positions[0]].decode()
    leading = prefix.rsplit("\n", 1)[-1]
    newline = "\r\n" if "\r\n" in original else "\n"
    if leading.strip():
        leading = indent[:-2]
        prefix += newline + leading
    insertion = "  " + (newline + leading + "  ").join(plugin.splitlines()) + newline + leading
    result = prefix + insertion + data[positions[0]:].decode()
    ET.fromstring(result)
    return result


def maven_files(kit, pack, v5, inventory=None):
    repository = kit / "dependency-repository"
    files = list(tooling(repository, v5))
    location = Path(os.path.relpath(kit / WORK, pack)).as_posix()
    if pack != kit / "starter" and (kit.parent != pack.parent or not re.fullmatch(r"[\w.-]+", kit.name)):
        raise ValueError("Use sibling folders and a simple kit name such as Meta-Data-Authoring-Kit "
                         "without spaces. See docs/MAVEN_SETUP.md for other layouts.")
    options = [f"-Dmaven.repo.local={location}", "-nsu", TIMESTAMP]
    for key, relative in files:
        digest = hashlib.sha256((repository / relative).read_bytes()).hexdigest()
        if inventory is not None:
            cached = kit / WORK / relative
            if (inventory.get("dependency-repository/" + relative) != digest or not cached.is_file()
                    or hashlib.sha256(cached.read_bytes()).hexdigest() != digest):
                raise ValueError(f"Missing or changed {relative}. Prepare the matching kit with "
                                 "downloads/prepare_kit.py before configuring Maven.")
        options.append(f"-D{key}={digest}")
    config = pack / ".mvn/maven.config"
    # The V4 reactor is an aggregator, built last. Guard the actual pack before it uses Studio.
    module = pack if (pack / "src/main/resources/studio/metapack").is_dir() else pack / "example-pack"
    pom = module / "pom.xml"
    if config.parent.is_symlink() or config.is_symlink() or module.is_symlink() or pom.is_symlink():
        raise ValueError("Refusing to edit linked Maven files.")
    before = config.read_bytes().decode() if config.exists() else ""
    if config.exists():
        lines = before.splitlines()
        keys = [key for key, _ in files]
        if (len(lines) != len(options) or lines[1:3] != options[1:3]
                or not re.fullmatch(r"-Dmaven\.repo\.local=\.\./[\w./-]*work/maven-repository", lines[0])
                or any(not re.fullmatch("-D" + re.escape(key) + "=[a-f0-9]{64}", line)
                       for key, line in zip(keys, lines[3:]))):
            raise ValueError("Existing .mvn/maven.config contains custom options. Review the starter's "
                             "defaults and merge them manually. No files changed.")
    original = pom.read_bytes().decode()
    updated = guarded_pom(original, enforcer(files, "v5" if v5 else "v4"))
    newline = "\r\n" if "\r\n" in before else "\n"
    return {pom: (original, updated), config: (before, newline.join(options) + newline)}


def configure(kit, pack, apply=False):
    receipt = json.loads((kit / "build-receipt.json").read_text(encoding="utf-8"))
    manifests = [p for base in (pack, pack / "example-pack")
                 for p in base.glob("src/main/resources/studio/metapack/*/metapack.json")]
    if len(manifests) != 1:
        raise ValueError("Run from the root of a single Studio meta-pack or its example-pack reactor.")
    manifest = json.loads(manifests[0].read_text(encoding="utf-8"))
    for key in ("ikasanVersion", "generatorApiVersion"):
        if manifest.get(key) != receipt[key]:
            raise ValueError(f"Pack {key} must match the prepared kit ({receipt[key]}). Check the kit target.")
    inventory = json.loads((kit / "inventory.json").read_text(encoding="utf-8"))["files"]
    edits = maven_files(kit, pack, receipt["ikasanVersion"] == "5.1.0", inventory)
    changes = {path: pair for path, pair in edits.items() if pair[0] != pair[1]}
    if not changes:
        print("Maven defaults already match the kit. Run mvn clean package on JDK 17.")
        return
    for path, (before, after) in changes.items():
        name = path.relative_to(pack).as_posix()
        sys.stdout.writelines(difflib.unified_diff(before.splitlines(True), after.splitlines(True),
                                                  fromfile="a/" + name, tofile="b/" + name))
    if not apply:
        print("Preview only. Review the paths and checksums, then repeat with --apply.")
        return
    for path, (before, after) in changes.items():
        path.parent.mkdir(exist_ok=True)
        if path.exists() and path.read_bytes().decode() != before:
            raise ValueError(f"{path} changed during review. Check your working tree before retrying.")
        path.write_bytes(after.encode())
    print("Review the pack POM and .mvn/maven.config together. Run mvn clean package on JDK 17.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pack", nargs="?", type=Path, default=Path.cwd(), help="Existing pack root (default: current directory).")
    parser.add_argument("--apply", action="store_true", help="Apply the proposed Maven changes.")
    args = parser.parse_args()
    try:
        configure(Path(__file__).resolve().parent, args.pack.resolve(), args.apply)
    except (OSError, ValueError, ET.ParseError, expat.ExpatError, KeyError) as error:
        sys.exit("Maven setup failed: " + str(error))
