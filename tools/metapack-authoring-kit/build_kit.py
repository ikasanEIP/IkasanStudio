#!/usr/bin/env python3
"""Build a public VDI kit, warming an isolated curated Maven repository and proving an offline rebuild."""
import argparse
from datetime import datetime, timezone
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
SOURCE = Path(__file__).resolve().parent
ARTIFACTS = ("studio-generator", "studio-test-kit", "studio-pack-v4")
V5_ARTIFACTS = ("studio-generator", "studio-test-kit", "studio-pack-v5-release")
V4_REVISION = "0.1.3-SNAPSHOT"
V4_JAR = "example-pack-" + V4_REVISION + ".jar"
V5_ID = "VdiExampleIkasan5"
V5_REVISION = "1.0.4"
V5_JAR = "vdi-ikasan5-metapack-" + V5_REVISION + ".jar"
NS = "{http://maven.apache.org/POM/4.0.0}"
# Pin lifecycle plugins too: Maven releases have different lifecycle defaults.
PLUGINS = {"maven-clean-plugin": "3.4.1", "maven-resources-plugin": "3.3.1",
           "maven-jar-plugin": "3.4.2", "maven-install-plugin": "3.1.4"}


def run(command, cwd=ROOT, log=None):
    print("Running:", " ".join(map(str, command)), flush=True)
    if log is None:
        subprocess.run(list(map(str, command)), cwd=cwd, check=True)
    else:
        with Path(log).open("w", encoding="utf-8") as output:
            subprocess.run(list(map(str, command)), cwd=cwd, stdout=output, stderr=subprocess.STDOUT, check=True)


def copy_public_tree(source, target, *, dirs_exist_ok=False):
    shutil.copytree(source, target, ignore=shutil.ignore_patterns(
        "target", "build", ".git", ".idea", "__pycache__", "*.pyc"), dirs_exist_ok=dirs_exist_ok)


def prepare_starter(destination):
    copy_public_tree(ROOT / "ikasan-studio-ancillary/example-metapack", destination)
    for path in destination.rglob("*"):
        if path.is_file() and path.suffix in (".xml", ".json", ".java", ".md", ".ftl"):
            text = path.read_text(encoding="utf-8").replace("ExampleIkasan4", "SharedIkasan4")
            path.write_text(text.replace("0.1.2-SNAPSHOT", V4_REVISION), encoding="utf-8")
    original = destination / "example-pack/src/main/resources/studio/metapack/ExampleIkasan4"
    original.rename(original.with_name("SharedIkasan4"))
    pin_lifecycle_plugins(destination)


def pin_lifecycle_plugins(destination):
    ET.register_namespace("", NS[1:-1])
    for pom in destination.rglob("pom.xml"):
        tree = ET.parse(pom)
        project = tree.getroot()
        build = project.find(NS + "build")
        if build is None:
            build = ET.SubElement(project, NS + "build")
        management = build.find(NS + "pluginManagement")
        if management is None:
            management = ET.SubElement(build, NS + "pluginManagement")
        plugins = management.find(NS + "plugins")
        if plugins is None:
            plugins = ET.SubElement(management, NS + "plugins")
        for artifact, version in PLUGINS.items():
            plugin = ET.SubElement(plugins, NS + "plugin")
            ET.SubElement(plugin, NS + "artifactId").text = artifact
            ET.SubElement(plugin, NS + "version").text = version
        ET.indent(tree, space="  ")
        tree.write(pom, encoding="utf-8", xml_declaration=True)


def prepare_v5_starter(destination):
    # Reuse the independent Maven host/probes, but copy the *current* official V5 resources,
    # not the older independent example's baseline. The kit has its own ID and coordinates.
    copy_public_tree(ROOT / "ikasan-studio-ancillary/ikasan5-metapack", destination)
    resources = destination / "src/main/resources/studio/metapack"
    shutil.rmtree(resources / "ExampleIkasan5")
    baseline = ROOT / "headless/studio-pack-v5-release/src/main/resources/studio/metapack/V5.1.0"
    pack = resources / V5_ID
    copy_public_tree(baseline, pack)
    for path in pack.rglob("*.json"):
        original = path.read_text(encoding="utf-8")
        updated = original.replace('"V5.1.0"', '"' + V5_ID + '"')
        if updated != original:
            path.write_text(updated, encoding="utf-8")
    manifest_path = pack / "metapack.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    baseline_revision = manifest["packVersion"]
    if manifest["generatorApiVersion"] > 8:
        raise ValueError("Review the V5 kit contract against the new official baseline API before rebuilding")
    manifest.update(id=V5_ID, packVersion=V5_REVISION, generatorApiVersion=8)
    # The two VDI starters demonstrate the same deployment layout with a configuration service.
    manifest["distribution"]["defaultProfile"] = "IKASAN_SHELL_CONFIG_SERVICE"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    # One public standard component demonstrates grouping; no shared-library implementation is added.
    descriptor = pack / "library/Producer/components/DevNullProducer/component-meta_en_GB.json"
    metadata = json.loads(descriptor.read_text(encoding="utf-8"))
    metadata["paletteGroup"] = "Example"
    descriptor.write_text(json.dumps(metadata, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    pom = destination / "pom.xml"
    tree = ET.parse(pom)
    tree.getroot().find(NS + "artifactId").text = "vdi-ikasan5-metapack"
    tree.getroot().find(NS + "version").text = V5_REVISION
    ET.register_namespace("", NS[1:-1])
    tree.write(pom, encoding="utf-8", xml_declaration=True)
    for path in (destination / "src/test").rglob("*.java"):
        updated = path.read_text(encoding="utf-8").replace("ExampleIkasan5", V5_ID)
        path.write_text(updated, encoding="utf-8")
    shutil.copy2(SOURCE / "v5-starter/PackContractTest.java", destination / "src/test/java/org/ikasan/metapack/PackContractTest.java")
    pin_lifecycle_plugins(destination)
    return baseline_revision


def copy_reference_docs(kit, v5):
    """Keep links between the selected manuals usable without a Studio checkout."""
    docs = kit / "reference"
    docs.mkdir()
    pack = ROOT / "src/main/resources/studio/metapack"
    example = ROOT / "ikasan-studio-ancillary" / ("ikasan5-metapack" if v5 else "example-metapack")
    manuals = {ROOT / "docs" / name: name for name in (
        "CustomMetaPackHandover.md", "MetaPackCopilotGuide.md", "IndependentMetaPackArtifacts.md", "IkasanRuntimeJson.md",
        "MetaPackTeamHandoverTemplate.md", "TestingEngineAndMetaPacks.md", "ComponentDocumentation.md", "ProjectLayout.md",
        "ExistingModuleAdoption.md", "SourceAssistedModuleImport.md", "ProjectFilesAndRecovery.md")}
    manuals.update({example / "README.md": "ExampleMetaPack.md", ROOT / "headless/README.md": "HeadlessEngine.md",
                    SOURCE / "README.md": "KitBuilder.md", pack / "METAPACK.md": "METAPACK.md",
                    pack / "METAPACK_COMPLIANCE.md": "METAPACK_COMPLIANCE.md"})
    targets = {**manuals, example / "AGENTS.md": "../starter/AGENTS.md", pack / "schema": "../schemas/",
               SOURCE / "content/docs/APPLICATION_ACCEPTANCE.md": "../docs/APPLICATION_ACCEPTANCE.md",
               SOURCE / "content/docs/MAVEN_SETUP.md": "../docs/MAVEN_SETUP.md"}
    # Only repository-relative manual and schema links, leaving inline Markdown examples intact.
    link = re.compile(r"(?<![`!])\[([^\[\]]+)\]\(([\w./-]+\.md|[\w./-]*schema/)(#[^\s)]+)?\)")
    for source, name in manuals.items():
        def local_link(match):
            label, path, anchor = match.groups()
            target = (source.parent / path).resolve()
            if target in targets:
                return f"[{label}]({targets[target]}{anchor or ''})"
            # A repository-only document is a reference for maintainers, not an offline link.
            return f"{label} (`{target.relative_to(ROOT).as_posix()}` in the Studio checkout)"

        text = link.sub(local_link, source.read_text(encoding="utf-8"))
        if name == "ExampleMetaPack.md":
            text = ("> This manual describes the Maven example in the Studio checkout. "
                    "For this kit's pack ID, build and installation, follow the "
                    "[kit README](../README.md) and [starter guide](../starter/README.md).\n\n" + text)
        (docs / name).write_text(text, encoding="utf-8")
    copy_public_tree(pack / "schema", kit / "schemas")


def seed_studio_artifacts(repository, artifacts=ARTIFACTS):
    for artifact in artifacts:
        module = ROOT / "headless" / artifact
        pom = module / "build/publications/library/pom-default.xml"
        version = ET.parse(pom).getroot().findtext(NS + "version")
        target = repository / "org/ikasan/studio" / artifact / version
        target.mkdir(parents=True, exist_ok=True)
        for suffix, source in ((".pom", pom), (".jar", module / "build/libs" / (artifact + "-" + version + ".jar")),
                               ("-sources.jar", module / "build/libs" / (artifact + "-" + version + "-sources.jar"))):
            shutil.copy2(source, target / (artifact + "-" + version + suffix))
        # Mark these as locally installed, independent of any external repository ID.
        (target / "_remote.repositories").write_text("".join(p.name + ">=\n" for p in target.iterdir() if p.suffix in (".jar", ".pom")), encoding="utf-8")


class ArtifactMirror:
    """Serve only requested Maven artifacts. Never copy user settings, credentials or the entire cache."""
    def __init__(self, cache, gradle_cache=None):
        self.cache = cache.resolve()
        self.gradle_cache = gradle_cache.resolve() if gradle_cache is not None else None
        self.requests = set()
        self.downloaded_checksums = {}
        mirror = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_GET(self):
                relative = urllib.parse.unquote(urllib.parse.urlsplit(self.path).path).lstrip("/")
                try:
                    candidate = (mirror.cache / relative).resolve()
                    if not candidate.is_relative_to(mirror.cache) or candidate.name in ("settings.xml", "settings-security.xml"):
                        self.send_error(404)
                        return
                    if relative.endswith((".sha1", ".md5")):
                        suffix = candidate.suffix
                        base = mirror.cached_file(relative[:-len(suffix)])
                        algorithm = "sha1" if suffix == ".sha1" else "md5"
                        if base is not None:
                            data = hashlib.new(algorithm, base.read_bytes()).hexdigest().encode()
                        else:
                            data = mirror.downloaded_checksums.get((relative[:-len(suffix)], algorithm))
                            if data is None:
                                self.send_error(404)
                                return
                    else:
                        cached = mirror.cached_file(relative)
                        if cached is not None:
                            data = cached.read_bytes()
                        else:
                            url = "https://repo.maven.apache.org/maven2/" + urllib.parse.quote(relative, safe="/")
                            with urllib.request.urlopen(url, timeout=30) as response:
                                data = response.read()
                            for algorithm in ("sha1", "md5"):
                                mirror.downloaded_checksums[(relative, algorithm)] = hashlib.new(algorithm, data).hexdigest().encode()
                    mirror.requests.add(relative)
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)
                except (OSError, urllib.error.URLError):
                    self.send_error(404)

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)

    def cached_file(self, relative):
        candidate = (self.cache / relative).resolve()
        if not candidate.is_relative_to(self.cache) or candidate.name in ("settings.xml", "settings-security.xml"):
            return None
        if candidate.suffix not in (".jar", ".pom", ".xml", ".module"):
            return None
        if candidate.is_file():
            return candidate
        # Gradle's module cache is a useful fallback for recently updated public dependencies.
        # Look up exactly the requested Maven group/artifact/version/file, never copy a cache tree.
        parts = Path(relative).parts
        if self.gradle_cache is None or len(parts) < 4 or ".." in parts:
            return None
        group, artifact, version, name = ".".join(parts[:-3]), *parts[-3:]
        module = self.gradle_cache / group / artifact / version
        candidates = []
        if module.is_dir():
            for hash_directory in module.iterdir():
                candidate = hash_directory / name
                if candidate.is_file() and candidate.resolve().is_relative_to(self.gradle_cache):
                    candidates.append(candidate.resolve())
        return candidates[0] if len(candidates) == 1 else None

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *_):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()


def clean_repository(repository):
    for path in repository.rglob("*"):
        if path.is_file() and (path.name.endswith((".lastUpdated", ".lock")) or path.name == "resolver-status.properties"):
            path.unlink()


def source_date():
    """Use a reproducible input date, including for a checkout extracted without Git."""
    epoch = os.environ.get("SOURCE_DATE_EPOCH")
    if epoch is None:
        try:
            epoch = subprocess.check_output(["git", "log", "-1", "--format=%ct"], cwd=ROOT,
                                            text=True, stderr=subprocess.DEVNULL).strip()
        except (OSError, subprocess.CalledProcessError):
            return datetime(1980, 1, 1, tzinfo=timezone.utc)
    if not re.fullmatch(r"[0-9]{1,12}", epoch) or int(epoch) > 253402300799:
        raise ValueError("SOURCE_DATE_EPOCH must be a UTC Unix timestamp in seconds.")
    return datetime.fromtimestamp(int(epoch), timezone.utc)


def mark_repository_portable(repository):
    # Only the isolated, public kit repository is touched. Maven's enhanced local
    # repository manager otherwise keys downloads to the bootstrap mirror ID, so
    # those same verified bytes could be unavailable with a VDI's approved settings.
    updated = source_date().strftime("%Y%m%d%H%M%S")
    for metadata in repository.rglob("maven-metadata-local.xml"):
        # The local install time of the public starter varies even for identical artifacts.
        text = metadata.read_text(encoding="utf-8")
        text = re.sub(r"<(lastUpdated|updated)>[0-9]{14}</\1>",
                      lambda match: f"<{match[1]}>{updated}</{match[1]}>", text)
        metadata.write_text(text, encoding="utf-8", newline="\n")
    for metadata in repository.rglob("_remote.repositories"):
        # Resolver inserts a wall-clock comment and writes entries in download order.
        contents = metadata.read_text(encoding="utf-8").splitlines()
        markers = [path.name + ">=" for path in sorted(metadata.parent.iterdir())
                   if path.is_file() and path.suffix in (".jar", ".pom")]
        origins = sorted(line for line in contents if line and not line.startswith(("#", "!")) and line not in markers)
        metadata.write_text("\n".join(origins + markers) + "\n", encoding="utf-8", newline="\n")


def seed_application_plugins(build, kit, maven, settings):
    """Resolve the generated reactor's extra source-root plugin in isolation, without a user POM."""
    project = build / "check-application-plugins"
    project.mkdir()
    (project / "pom.xml").write_text("""<project>
  <modelVersion>4.0.0</modelVersion>
  <groupId>org.example</groupId><artifactId>plugin-check</artifactId><version>1</version>
  <build><plugins><plugin>
    <groupId>org.codehaus.mojo</groupId><artifactId>build-helper-maven-plugin</artifactId><version>1.6</version>
    <executions><execution><phase>validate</phase>
      <goals><goal>add-source</goal><goal>add-test-source</goal></goals>
      <configuration><sources><source>generated</source></sources></configuration>
    </execution></executions>
  </plugin></plugins></build>
</project>
""", encoding="utf-8")
    repository = kit / "application-seed"
    command = [maven, "-B", "-nsu", "-Dmaven.repo.local=" + str(repository)]
    run([*command, "-s", settings, "-gs", settings, "validate"], project, build / "application-plugins.log")
    clean_repository(repository)
    mark_repository_portable(repository)
    offline = kit / "settings.xml"
    run([*command, "-o", "-s", offline, "-gs", offline, "validate"], project, build / "offline-plugins.log")


def inventory(root):
    return {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted(root.rglob("*")) if p.is_file() and p != root / "inventory.json"}


def archive_kit(root, archive):
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as output:
        for path in sorted(root.rglob("*")):
            if not path.is_file():
                continue
            entry = zipfile.ZipInfo(root.name + "/" + path.relative_to(root).as_posix(), (1980, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o100644 << 16
            output.writestr(entry, path.read_bytes())


def refresh_downloads(archive, directory, v5):
    """Stage complete, ordinary ZIPs before replacing the tracked files and their checksums."""
    directory.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=directory) as temporary:
        stage = Path(temporary)
        if v5:
            files = [stage / archive.name]
            shutil.copyfile(archive, files[0])
            checksums = stage / (archive.name + ".sha256")
        else:
            # Balance by compressed size without ever splitting a file between parts.
            files = [stage / f"{archive.stem}-part{number}.zip" for number in (1, 2)]
            checksums = stage / "SHA256SUMS.txt"
            with (zipfile.ZipFile(archive) as source, zipfile.ZipFile(files[0], "w") as first,
                  zipfile.ZipFile(files[1], "w") as second):
                sizes = {first: 0, second: 0}
                for entry in sorted(source.infolist(), key=lambda item: -item.compress_size):
                    part = min(sizes, key=sizes.get)
                    sizes[part] += entry.compress_size
                    part.writestr(entry, source.read(entry))
        lines = []
        for path in files:
            if path.stat().st_size >= 100 * 1024 * 1024:
                raise ValueError(f"{path.name} is too large for GitHub. Review the download layout.")
            with zipfile.ZipFile(path) as output:
                if not output.namelist() or output.testzip() is not None:
                    raise ValueError("Invalid download archive " + path.name)
            lines.append(hashlib.sha256(path.read_bytes()).hexdigest() + "  " + path.name + "\n")
        checksums.write_text("".join(lines), encoding="utf-8")
        for path in [*files, checksums]:
            path.replace(directory / path.name)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target", choices=("v4", "v5"), default="v4", help="Build the V4 or V5 public authoring kit.")
    parser.add_argument("--gradle-artifact-cache", type=Path,
                        default=Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1",
                        help="Read-through fallback for requested Maven coordinates in the Gradle module cache.")
    parser.add_argument("--maven", default=os.environ.get("MAVEN", "mvn"))
    parser.add_argument("--artifact-cache", type=Path, default=Path.home() / ".m2/repository",
                        help="Read-through artifact cache only; user settings are never read or copied.")
    parser.add_argument("--without-plugin", action="store_true", help="Explicitly omit the matching development plugin ZIP.")
    parser.add_argument("--refresh-downloads", action="store_true",
                        help="After verification, replace this target's tracked GitHub downloads and checksums.")
    args = parser.parse_args()
    if args.refresh_downloads and args.without_plugin:
        parser.error("Tracked downloads require the matching Studio plugin. Omit --without-plugin.")
    maven = shutil.which(args.maven)
    if maven is None:
        parser.error("Maven is required; pass --maven /path/to/mvn")
    v5 = args.target == "v5"
    artifacts = V5_ARTIFACTS if v5 else ARTIFACTS
    kit_name = "ikasan5-metapack-authoring-kit" if v5 else "ikasan-metapack-authoring-kit"
    build = ROOT / "build" / ("metapack-authoring-kit-v5" if v5 else "metapack-authoring-kit")
    build.mkdir(parents=True, exist_ok=True)
    kit = build / kit_name
    if kit.exists():
        parser.error("Output already exists. Preserve or remove " + str(kit) + " before rebuilding.")
    kit.mkdir()
    copy_public_tree(SOURCE / "content", kit / "content-temp")
    for path in (kit / "content-temp").iterdir():
        shutil.move(str(path), kit / path.name)
    (kit / "content-temp").rmdir()
    shutil.copy2(SOURCE / "verify.py", kit / "verify.py")
    if v5:
        for path in (SOURCE / "content-v5").rglob("*"):
            if path.is_file():
                destination = kit / path.relative_to(SOURCE / "content-v5")
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(path, destination)
        baseline_revision = prepare_v5_starter(kit / "starter")
    else:
        prepare_starter(kit / "starter")
        baseline_revision = json.loads((ROOT / "src/main/resources/studio/metapack/V4.1.6/metapack.json").read_text(encoding="utf-8"))["packVersion"]
    shutil.copy2(kit / "docs/STARTER.md", kit / "starter/README.md")
    copy_public_tree(kit / ".github", kit / "starter/.github", dirs_exist_ok=True)
    copy_reference_docs(kit, v5)
    for name in ("LICENSE", "LICENSE.md", "LICENSE.txt", "NOTICE"):
        if (ROOT / name).is_file():
            shutil.copy2(ROOT / name, kit / name)
    tasks = [":" + artifact + ":" + task for artifact in artifacts
             for task in ("jar", "sourcesJar", "generatePomFileForLibraryPublication")]
    tasks.append(":studio-test-kit:acceptanceLibraries")
    run([ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"), "-p", "headless", "--offline", *tasks], log=build / "studio-artifacts.log")
    shutil.copytree(ROOT / "headless/studio-test-kit/build/acceptance-lib", kit / "acceptance/lib")
    repository = kit / "dependency-repository"
    seed_studio_artifacts(repository, artifacts)
    from content.configure_maven import maven_files
    for path, (_, content) in maven_files(kit, kit / "starter", v5).items():
        path.parent.mkdir(exist_ok=True)
        path.write_bytes(content.encode())
    with ArtifactMirror(args.artifact_cache, args.gradle_artifact_cache) as mirror:
        settings = build / "bootstrap-settings.xml"
        settings.write_text((kit / "settings.xml").read_text().replace(
            "https://repo.maven.apache.org/maven2", "http://127.0.0.1:" + str(mirror.server.server_port)), encoding="utf-8")
        run([maven, "-B", "-nsu", "-s", settings, "-gs", settings, "-Dmaven.repo.local=" + str(repository),
             "-Djava.awt.headless=true", "clean", "install"], cwd=kit / "starter", log=build / "bootstrap.log")
        seed_application_plugins(build, kit, maven, settings)
        requested = sorted(mirror.requests)
    mark_repository_portable(repository)
    # Also check offline use under the VDI's own mirror ID on a fresh repository copy.
    portable_repo = build / "portable-repository-test"
    shutil.copytree(repository, portable_repo)
    alternate_settings = build / "portable-settings.xml"
    alternate_settings.write_text((kit / "settings.xml").read_text(encoding="utf-8").replace("vdi-kit", "alternative-approved-mirror"), encoding="utf-8")
    run([maven, "-B", "-o", "-nsu", "-s", alternate_settings, "-gs", alternate_settings,
         "-Dmaven.repo.local=" + str(portable_repo), "-Djava.awt.headless=true", "clean", "verify"],
        cwd=kit / "starter", log=build / "portable-repository.log")
    samples = kit / "samples"
    samples.mkdir()
    if v5:
        shutil.copy2(kit / "starter/target" / V5_JAR, samples / V5_JAR)
        shutil.copy2(kit / "starter/target/demo-render/model.json", samples / "model.json")
    else:
        shutil.copy2(kit / "starter/example-pack/target" / V4_JAR, samples / "shared-ikasan4-example-pack.jar")
        shutil.copy2(kit / "starter/example-runtime/target/example-runtime-0.1.0-SNAPSHOT.jar", samples / "example-runtime-0.1.0-SNAPSHOT.jar")
        shutil.copy2(kit / "starter/example-pack/target/samples/model.json", samples / "model.json")
    if not args.without_plugin:
        run([ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"), "buildPlugin", "verifyReleaseArchive",
             "-PstudioSandboxDirectory=build/authoring-kit-sandbox", "--offline"], log=build / "plugin.log")
        properties = {key.strip(): value.strip() for key, value in (
            line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
            if "=" in line and not line.lstrip().startswith("#"))}
        version = properties["pluginVersion"]
        candidates = list((ROOT / "build/distributions").glob("*-" + version + ".zip"))
        if len(candidates) != 1:
            raise ValueError("Cannot identify the matching plugin archive")
        (kit / "plugin").mkdir()
        shutil.copy2(candidates[0], kit / "plugin" / candidates[0].name)
    # Ship public engine/test-kit source for API context without shipping the entire Studio checkout.
    for artifact in ("studio-generator", "studio-test-kit"):
        source_jar = next((repository / "org/ikasan/studio" / artifact).rglob("*-sources.jar"))
        with zipfile.ZipFile(source_jar) as archive:
            archive.extractall(kit / "public-api-source" / artifact)
    # Discard only outputs within this kit; the Maven install above remains in the kit repository.
    for target in list((kit / "starter").rglob("target")):
        if target.is_dir():
            shutil.rmtree(target)
    clean_repository(repository)
    try:
        revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True, stderr=subprocess.DEVNULL).strip()
        dirty = bool(subprocess.check_output(["git", "status", "--porcelain", "--", ".",
                     ":(exclude)downloads/metapack-authoring-kit*/*.zip*",
                     ":(exclude)downloads/metapack-authoring-kit*/SHA256SUMS.txt"], cwd=ROOT, text=True).strip())
    except (OSError, subprocess.CalledProcessError):
        revision, dirty = None, None  # Source ZIPs have no Git metadata; file hashes still identify delivered bytes.
    manifest_files = list((kit / "starter").rglob("metapack.json"))
    # V4 assembly contains copied baseline resources only under target, which is removed above.
    if len(manifest_files) != 1:
        raise ValueError("Expected exactly one starter manifest")
    manifest = json.loads(manifest_files[0].read_text(encoding="utf-8"))
    receipt = {"sourceDateUtc": source_date().isoformat(), "studioCommit": revision,
               "workingTreeHadChanges": dirty, "ikasanVersion": manifest["ikasanVersion"], "packId": manifest["id"],
               "packVersion": manifest["packVersion"], "baselinePackVersion": baseline_revision,
               "generatorApiVersion": manifest["generatorApiVersion"], "jdk": 17,
               "applicationPack": "samples/" + (V5_JAR if v5 else "shared-ikasan4-example-pack.jar"),
               "generatedApplicationJdk": int(manifest["javaVersion"]), "containsPrivateComponents": False,
               "pluginIncluded": not args.without_plugin, "requestedArtifactPaths": requested,
               "validation": "isolated repository bootstrap; offline verification required before packaging"}
    (kit / "build-receipt.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    # Avoid IDE/import caches or private additions silently becoming distribution content.
    (kit / "inventory.json").write_text(json.dumps({"files": inventory(kit)}, indent=2) + "\n", encoding="utf-8")
    run([sys.executable, kit / "verify.py", "--maven", maven], log=build / "offline-verification.log")
    # Exercise the project's own repository selection with a different mirror ID.
    # No -Dmaven.repo.local, Studio environment variables or user settings.
    defaults = [maven, "-B", "-o", "-s", alternate_settings, "-gs", alternate_settings]
    run([*defaults, "clean", "package"], cwd=kit / "starter", log=build / "packaging.log")
    output = kit / "starter" / ("target/" + V5_JAR if v5 else "example-pack/target/" + V4_JAR)
    if output.read_bytes() != (kit / receipt["applicationPack"]).read_bytes():
        raise ValueError("Clean package produced different bytes from the verified starter JAR")
    receipt["repeatablePackage"] = hashlib.sha256(output.read_bytes()).hexdigest()
    # A same-coordinate tooling swap must be rejected before pack compilation.
    mismatch = subprocess.run([*defaults, "-Dstudio-generator.jar.sha256=" + "0" * 64, "validate"],
                              cwd=kit / "starter", stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    (build / "wrong-generator.log").write_text(mismatch.stdout, encoding="utf-8")
    if mismatch.returncode == 0 or "Wrong studio-generator-" not in mismatch.stdout:
        raise ValueError("The starter did not diagnose a generator checksum mismatch. See wrong-generator.log.")
    run([sys.executable, "-B", kit / "verify_application.py", "--generate-only",
         "--output", build / "acceptance-preview"], log=build / "acceptance-preview.log")
    receipt["applicationAcceptance"] = "Workspace generated. Application build, ZIP and delivery checks require a separate run."
    # Offline verification generates target output and installs the example. Do not ship build output.
    for target in list((kit / "starter").rglob("target")):
        if target.is_dir():
            shutil.rmtree(target)
    if (kit / "work").exists():
        shutil.rmtree(kit / "work")
    clean_repository(repository)
    receipt["validation"] = ("PASS: isolated-repository bootstrap, offline clean install, offline verification with a different Maven mirror ID, pack contracts, deterministic rendering, separate-JVM installation/restart discovery, palette group and bundled documentation validation; generated JDK 25 application compilation/runtime not verified" if v5 else
                             "PASS: isolated-repository bootstrap, offline clean install, offline verification with a different Maven mirror ID, generated-factory compilation, pack contracts and packaged-JAR installer validation")
    (kit / "build-receipt.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    (kit / "inventory.json").write_text(json.dumps({"files": inventory(kit)}, indent=2) + "\n", encoding="utf-8")
    archive = build / (kit_name + ".zip")
    archive_kit(kit, archive)
    (archive.with_suffix(".zip.sha256")).write_text(hashlib.sha256(archive.read_bytes()).hexdigest() + "  " + archive.name + "\n", encoding="utf-8")
    print("Created", archive, flush=True)
    if args.refresh_downloads:
        directory = ROOT / "downloads" / build.name
        refresh_downloads(archive, directory, v5)
        print("Updated", directory, flush=True)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        print("Kit build failed: " + str(error) + ". See build/metapack-authoring-kit*/ logs.", file=sys.stderr)
        sys.exit(1)
