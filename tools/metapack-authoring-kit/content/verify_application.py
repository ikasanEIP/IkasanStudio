#!/usr/bin/env python3
"""Generate a new Studio workspace, build the reactor, inspect its ZIP and optionally exercise delivery."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

from acceptance.distribution import check, inspect_distribution, sha256
from acceptance.runtime import BindingError, run_application

ROOT = Path(__file__).resolve().parent
PROFILES = ("STUDIO_STANDALONE", "IKASAN_SHELL", "IKASAN_SHELL_CONFIG_SERVICE")
STAGES = ("workspace", "build", "distribution", "startup", "firstDelivery", "idleReadiness", "laterDelivery")


class Report:
    def __init__(self, output, scope):
        self.path = output / "report.json"
        self.data = {"scope": scope, "stages": dict.fromkeys(STAGES, "NOT_RUN"),
                     "configurationBinding": "NOT_RUN",
                     "deploymentPipeline": "NOT_RUN", "shellLaunch": "NOT_RUN"}
        self.current = None

    def save(self):
        temp = self.path.with_suffix(".tmp")
        temp.write_text(json.dumps(self.data, indent=2) + "\n", encoding="utf-8")
        temp.replace(self.path)

    def stage(self, name):
        if self.current:
            self.data["stages"][self.current] = "PASS"
            if self.current == "firstDelivery":
                self.data["configurationBinding"] = "PASS"
            print("PASS", self.current, flush=True)
        self.current = name
        if name:
            self.data["stages"][name] = "RUNNING"
            print("Checking", name, flush=True)
        self.save()

    def stop(self, status, message):
        self.data["stages"][self.current] = status
        self.data["detail"] = message
        self.save()
        print(status, self.current, message, file=sys.stderr)


def arguments(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="New private directory for all evidence")
    parser.add_argument("--pack-jar", type=Path, help="Trusted pack JAR (default: shipped sample)")
    parser.add_argument("--pack", help="Require this pack ID")
    parser.add_argument("--model", type=Path, help="Saved Studio model for this pack (default: file delivery fixture)")
    parser.add_argument("--sources", type=Path, help="Reviewed developer src/main directory for the supplied model")
    parser.add_argument("--properties", type=Path, help="Non-secret shared properties for the supplied model")
    parser.add_argument("--profile", choices=PROFILES, help="Defaults to the selected pack's deployment profile")
    parser.add_argument("--group-id", default="org.example.acceptance")
    parser.add_argument("--artifact-id", default="acceptance")
    parser.add_argument("--version", default="1.0.0")
    parser.add_argument("--deployment", help="Shell deployment name (default: artifact ID)")
    parser.add_argument("--independent-h2", action=argparse.BooleanOptionalAction)
    parser.add_argument("--migration-tools", action=argparse.BooleanOptionalAction)
    parser.add_argument("--require-library", action="append", default=[], metavar="NAME.jar",
                        help="Require and hash this packaged runtime dependency (repeatable)")
    parser.add_argument("--app-java-home", type=Path, help="Application JDK for Maven and launch")
    parser.add_argument("--maven", default="mvn")
    parser.add_argument("--repository", type=Path, help="Application Maven cache (default: your normal cache)")
    parser.add_argument("--settings", type=Path, help="Approved application Maven settings")
    parser.add_argument("--resolve", action="store_true", help="Allow Maven to resolve dependencies (default: offline)")
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument("--generate-only", action="store_true", help="Stop before Maven")
    scope.add_argument("--runtime", action="store_true", help="Start and test the packaged application")
    parser.add_argument("--probe", type=Path, help="Trusted Python delivery probe for a supplied model")
    parser.add_argument("--timeout", type=int, default=120, help="Seconds per startup or delivery")
    parser.add_argument("--idle-seconds", type=int, default=5)
    parser.add_argument("--port", type=int, default=0, help="Application HTTP port (default: free loopback port)")
    args = parser.parse_args(argv)
    if (args.sources or args.properties or args.probe) and not args.model:
        parser.error("--sources, --properties and --probe require an explicit --model")
    if args.probe and not args.runtime:
        parser.error("--probe requires --runtime")
    if args.require_library and args.generate_only:
        parser.error("--require-library needs a distribution build")
    if min(args.timeout, args.idle_seconds) < 1 or not 0 <= args.port <= 65535:
        parser.error("Timeout and idle seconds must be positive and port must be 0–65535")
    return args


def developer_files(args, workspace, shared):
    main = workspace / "jar/src/main"
    if not args.model:
        target = main / "java/org/example/acceptance/delivery"
        target.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / "acceptance/ReceiptProducer.java", target / "ReceiptProducer.java")
        with shared.open("a", encoding="utf-8") as stream:
            stream.write("\nacceptance.marker=bound\n")
            # In-memory H2 has no files to back up. Retain the pack's other Spring exclusions.
            settings = (workspace / "generated/src/main/resources/application.properties").read_text(encoding="utf-8")
            if re.search(r"^datasource\.url=jdbc:h2:mem:", settings, re.MULTILINE):
                exclusions = re.findall(r"^spring\.autoconfigure\.exclude=(.*)$", settings, re.MULTILINE)
                exclusions.append("org.ikasan.backup.IkasanBackupAutoConfiguration")
                stream.write("spring.autoconfigure.exclude=" + ",".join(exclusions) + "\n")
        return
    if args.properties:
        shutil.copyfile(args.properties, shared)
    if args.sources:
        check(args.sources.is_dir() and not args.sources.is_symlink(), "Supply a developer src/main directory")
        folders = [args.sources / name for name in ("java", "resources")]
        check(any(folder.is_dir() for folder in folders), "Expected java/ or resources/ under --sources")
        for folder in folders:
            check(not folder.is_symlink(), "Linked source folders are unsupported")
            if folder.is_dir():
                for path in folder.rglob("*"):
                    target = main / path.relative_to(args.sources)
                    check(not path.is_symlink() and (path.is_dir() or path.is_file()), "Unsupported source entry")
                    if path.is_file():
                        check(not target.exists(), "Developer file conflicts with generated workspace: " + target.name)
                        target.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copyfile(path, target)


def generate(args: argparse.Namespace, output: Path, report: Report):
    libs = ROOT / "acceptance/lib"
    receipt = ROOT / "build-receipt.json"
    pack = args.pack_jar
    if receipt.exists():
        kit = json.loads(receipt.read_text(encoding="utf-8"))
        report.data["kit"] = {key: kit[key] for key in ("studioCommit", "workingTreeHadChanges", "generatorApiVersion")}
        pack = pack or ROOT / kit["applicationPack"]
    elif ROOT.name == "content" and ROOT.parent.name == "metapack-authoring-kit":
        libs = ROOT.parents[2] / "headless/studio-test-kit/build/acceptance-lib"
    check(pack and pack.is_file(), "Supply --pack-jar pointing to a built pack")
    check(libs.is_dir(), "Missing acceptance libraries. Prepare the updated kit or build :studio-test-kit:acceptanceLibraries")
    with zipfile.ZipFile(pack) as jar:
        manifests = [name for name in jar.namelist() if name.endswith("/metapack.json")]
        check(len(manifests) == 1, "Expected exactly one pack manifest")
        manifest = json.loads(jar.read(manifests[0]))
    report.data["pack"] = {key: manifest[key] for key in
                           ("id", "packVersion", "generatorApiVersion", "ikasanVersion", "javaVersion")}
    report.data["pack"]["sha256"] = sha256(pack)
    check(not args.pack or args.pack == manifest["id"], "Unexpected pack ID " + manifest["id"])
    report.data["fixture"] = "supplied-model" if args.model else "public-file-delivery"
    if args.model:
        report.data["inputModelSha256"] = sha256(args.model)
    request = {"packJar": str(pack.resolve()), "model": str(args.model.resolve()) if args.model else None,
               "profile": args.profile, "deployment": args.deployment or args.artifact_id,
               "groupId": args.group_id, "artifactId": args.artifact_id, "version": args.version,
               "independentH2": args.independent_h2, "migrationTools": args.migration_tools}
    (output / "request.json").write_text(json.dumps(request), encoding="utf-8")
    workspace = output / "workspace"
    with (output / "generation.log").open("wb") as log:
        result = subprocess.run(["java", "-Djava.awt.headless=true", "-cp", str(libs / "*"),
                                 "org.ikasan.studio.testkit.AcceptanceWorkspace", "request.json", "workspace"],
                                cwd=output, stdout=log, stderr=subprocess.STDOUT)
    check(result.returncode == 0, "Studio generation failed. Check the model, pack revision and profile in generation.log")
    check(sha256(pack) == report.data["pack"]["sha256"], "Pack changed during generation")
    if args.model:
        check(sha256(args.model) == report.data["inputModelSha256"], "Model changed during generation")
    shared = list((workspace / "config").glob("*.properties"))
    check(len(shared) == 1, "Expected a single shared configuration file")
    developer_files(args, workspace, shared[0])
    report.data["modelSha256"] = sha256(workspace / "generated/src/main/model/model.json")
    pom = ET.parse(workspace / "pom.xml")
    properties = {element.tag.split("}")[-1]: element.text for element in pom.find("{*}properties")}
    project = {key: pom.findtext("{*}" + key) for key in ("groupId", "artifactId", "version")}
    for key in ("independentH2", "migrationTools", "shellNeedsCrypto"):
        project[key] = properties.get("studio.distribution." + key) == "true"
    project.update(profile=properties["studio.distribution.profile"], deployment=properties["studio.distribution.name"],
                   ikasanVersion=properties["version.ikasan"], shared=shared[0].name)
    report.data["project"] = project
    expected = args.profile or manifest.get("distribution", {}).get("defaultProfile", "STUDIO_STANDALONE")
    check(project["profile"] == expected and project["ikasanVersion"] == manifest["ikasanVersion"],
          "Generated project does not target the requested profile and Ikasan version")
    for key in ("groupId", "artifactId", "version", "deployment", "independentH2", "migrationTools"):
        check(request[key] is None or project[key] == request[key], "Generated project differs from requested " + key)
    return workspace, project


def build(args: argparse.Namespace, output: Path, workspace: Path, report: Report):
    jdk = str(report.data["pack"]["javaVersion"])
    env = os.environ.copy()
    home = args.app_java_home or env.get("JDK_" + jdk + "_HOME") or env.get("JAVA_HOME")
    if home:
        env["JAVA_HOME"] = str(Path(home).resolve())
        env["PATH"] = str(Path(home).resolve() / "bin") + os.pathsep + env["PATH"]
    java = shutil.which("java", path=env["PATH"])
    maven = shutil.which(args.maven)
    check(maven and java and (not home or Path(java).resolve().is_relative_to(Path(home).resolve())),
          f"Provide Maven and JDK {jdk} using --maven and --app-java-home")
    version = subprocess.run([maven, "-version"], cwd=workspace, env=env, capture_output=True, text=True)
    plain = re.sub(r"\x1b\[[0-9;]*m", "", version.stdout)
    mvn = re.search(r"Apache Maven (\d+)\.(\d+)\.(\d+)", plain)
    check(mvn and mvn[1] == "3" and tuple(map(int, mvn.groups())) >= (3, 8, 6),
          "Use Maven 3.8.6 or a newer Maven 3.x with a working application JDK")
    check(version.returncode == 0 and re.search(r"Java version:\s*" + re.escape(jdk) + r"[.\-\s,]", plain),
          f"Maven must run on JDK {jdk}. Set --app-java-home")
    report.data["build"] = {"maven": ".".join(mvn.groups()), "jdk": jdk, "offline": not args.resolve}
    command = [maven, "-B", "-V", "-nsu"]
    if not args.resolve:
        command.append("-o")
    if args.settings:
        command += ["-s", str(args.settings.resolve(strict=True))]
    if args.repository:
        command.append("-Dmaven.repo.local=" + str(args.repository.resolve()))
    with (output / "build.log").open("wb") as log:
        result = subprocess.run(command + ["clean", "verify"], cwd=workspace, env=env, stdout=log, stderr=subprocess.STDOUT)
    check(result.returncode == 0, "Maven clean verify failed. Check application dependencies and errors in build.log")
    return java, env


def main(argv=None):
    args = arguments(argv)
    output = args.output.resolve()
    if args.sources and output.is_relative_to(args.sources.resolve()):
        print("Choose an output directory outside the source tree.", file=sys.stderr)
        return 2
    try:
        output.mkdir(mode=0o700, parents=True, exist_ok=False)
    except OSError as error:
        print("Choose a new output directory.", error, file=sys.stderr)
        return 2
    report = Report(output, "generation" if args.generate_only else "runtime" if args.runtime else "packaging")
    print("Evidence", report.path, flush=True)
    report.stage("workspace")
    try:
        workspace, project = generate(args, output, report)
        if not args.generate_only:
            report.stage("build")
            java, env = build(args, output, workspace, report)
            report.stage("distribution")
            details = inspect_distribution(workspace, project, args.require_library)
            report.data["distribution"] = details
            if args.runtime:
                report.stage("startup")
                if args.model and not args.probe:
                    report.stop("INCOMPLETE", "A supplied model needs --probe for runtime acceptance")
                    return 2
                if project["profile"] == "IKASAN_SHELL_CONFIG_SERVICE" and not env.get("CONFIG_SERVICE_URL"):
                    report.stop("INCOMPLETE", "Supply CONFIG_SERVICE_URL and reviewed settings for the Configuration Service")
                    return 2
                report.data["idleSeconds"] = args.idle_seconds
                report.data["probe"] = {"sha256": sha256(args.probe)} if args.probe else "file-receipts"
                run_application(output, workspace / "distribution/target" / details["filename"],
                                details, java, env, args, report.stage)
        report.stage(None)
        return 0
    except KeyboardInterrupt:
        report.stop("CANCELLED", "Interrupted")
        return 130
    except BindingError as error:
        report.data["configurationBinding"] = "FAIL"
        report.stop("FAIL", str(error))
        return 1
    except (OSError, ValueError, KeyError, TypeError, ET.ParseError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
        report.stop("FAIL", str(error))
        return 1


if __name__ == "__main__":
    sys.exit(main())
