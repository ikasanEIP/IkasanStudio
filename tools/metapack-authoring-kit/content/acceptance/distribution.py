"""Check the published layout, including the contents of application JARs, before launch."""
import hashlib
import io
import re
import stat
import zipfile


def sha256(path):
    with path.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
        return digest.hexdigest()


def check(condition, detail):
    if not condition:
        raise ValueError(detail)


def check_settings(names):
    forbidden = {"studio-local.properties", "studio-harness.properties", "studio-flow-test-wiring.json",
                 "local-execution-overrides.properties"}
    for name in names:
        folded = name.casefold()
        if (folded.rsplit("/", 1)[-1] in forbidden or "/config/local/" in "/" + folded
                or folded.endswith("-override.properties")):
            raise ValueError("Local or test settings in distribution: " + name)


def check_library(library, service):
    names = library.namelist()
    check_settings(names)
    check("org/ikasan/studio/boot/Application.class" in names, "Missing generated Application.class")
    check(("application.properties" in names) != service, "Unexpected application settings in application library")


def required_libraries(archive, prefix, required):
    evidence = {}
    for name in required:
        check(re.fullmatch(r"[^/\\]+\.jar", name), "Supply a JAR filename to --require-library")
        check(prefix + name in archive.namelist(), "Missing required runtime dependency: " + name)
        evidence[name] = hashlib.sha256(archive.read(prefix + name)).hexdigest()
    return evidence


def inspect_distribution(workspace, project, required=()):
    shell = project["profile"] != "STUDIO_STANDALONE"
    service = project["profile"] == "IKASAN_SHELL_CONFIG_SERVICE"
    artifact, version = project["artifactId"], project["version"]
    deployment = project["deployment"] if shell else artifact
    name = f"{deployment}-{version}"
    filename = f"{deployment}-distribution-{version}" + (".zip" if shell else "-dist.zip")
    target = workspace / "distribution/target"
    check(list(target.glob("*.zip")) == [target / filename], f"Expected exactly one distribution ZIP named {filename}")
    path = target / filename
    app = f"lib/{artifact}-jar-{version}.jar"
    with zipfile.ZipFile(path) as archive:
        entries = set()
        for info in archive.infolist():
            entry = info.filename.rstrip("/")
            parts = entry.split("/")
            check(parts[0] == name and all(part and not part.endswith((" ", ".")) for part in parts)
                  and not any(re.fullmatch(r"(?:aux|con|nul|prn|com\d|lpt\d)(?:\..*)?", part, re.I) for part in parts)
                  and not re.search(r'[\\:*?"<>|]', entry) and not stat.S_ISLNK(info.external_attr >> 16),
                  f"Invalid entry or wrong ZIP root. Expected {name}/")
            check(entry.casefold() not in entries, "Duplicate archive path: " + entry)
            entries.add(entry.casefold())
        check(archive.testzip() is None, "Corrupt distribution")
        files = {p[len(name) + 1:] for p in archive.namelist() if not p.endswith("/")}
        check_settings(files)

        def require(*paths):
            for item in paths:
                check(item in files, "Missing distribution file: " + item)
                info = archive.getinfo(name + "/" + item)
                check(info.file_size > 0, "Empty distribution file: " + item)
                if item.endswith(".sh"):
                    check(info.external_attr >> 16 & 0o111, "Missing execute permission: " + item)

        def read(item):
            return archive.read(name + "/" + item)

        if shell:
            require("ikasan-simple.sh", "ikasan-simple.bat", "ikasan-config-service.sh",
                    "ikasan-config-service.bat", f"lib/ikasan-shell-{project['ikasanVersion']}.jar")
            env = "config-service-env" if service else "simple-env"
            require(env + ".sh", env + ".bat")
            for ext in (".sh", ".bat"):
                check(b"@studio.distribution.name@" not in read(env + ext), "Unfiltered deployment name")
            h2 = [p for p in files if re.fullmatch(r"lib/h2-[^/]+\.jar", p)]
            check(len(h2) == int(project["independentH2"]), "Independent H2 selection differs from ZIP")
            migrations = [p for p in files if p.startswith("lib/migration/")]
            check(bool(migrations) == project["migrationTools"], "Migration tooling selection differs from ZIP")
            if migrations:
                require("lib/migration/liquibase-changelog-contents.sql")
                check(any(p.endswith(".jar") for p in migrations), "Missing migration libraries")
            if service:
                check(not any(p.startswith("config/") for p in files), "Unexpected external config in service ZIP")
                if project["shellNeedsCrypto"]:
                    require("lib/shell/spring-security-crypto.jar")
            else:
                require("config/application.properties", "config/module.properties", f"config/{project['shared']}")
                settings = read("config/application.properties").splitlines()
                check(b"spring.config.import=file:./config/module.properties" in settings and
                      ("module.jar.name=" + deployment).encode() in settings, "Incorrect file-based Shell settings")
            executable = f"lib/{name}.jar"
            require(executable)
            with zipfile.ZipFile(io.BytesIO(read(executable))) as boot:
                check_settings(boot.namelist())
                dependencies = required_libraries(boot, "BOOT-INF/lib/", required)
                check(b"Start-Class: org.ikasan.studio.boot.Application" in boot.read("META-INF/MANIFEST.MF"),
                      "Missing Spring Boot application entry point")
                if service:
                    settings = boot.read("BOOT-INF/classes/config/application.properties")
                    check(b"spring.config.import=configserver:" in settings
                          and ("spring.application.name=" + deployment).encode() in settings.splitlines(),
                          "Incorrect Configuration Service bootstrap")
                    check(any(p.startswith("BOOT-INF/lib/spring-cloud-config-client-") for p in boot.namelist()),
                          "Missing Config Client")
                with zipfile.ZipFile(io.BytesIO(boot.read("BOOT-INF/" + app))) as library:
                    check_library(library, service)
        else:
            require("bin/ikasan.sh", "bin/ikasan.bat", "bin/simple-env.sh", "bin/simple-env.bat",
                    "config/application.properties", f"config/{project['shared']}", app)
            dependencies = required_libraries(archive, name + "/lib/", required)
            with zipfile.ZipFile(io.BytesIO(read(app))) as library:
                check_library(library, False)
    return {"filename": filename, "sha256": sha256(path), "root": name, "profile": project["profile"],
            "application": executable if shell else app,
            "mavenArtifactId": artifact + "-distribution", "classifier": None if shell else "dist",
            "requiredLibrarySha256": dependencies, "contents": sorted(files)}
