#!/usr/bin/env python3
"""Check the Git downloads and prepare a public Ikasan meta-pack starter offline."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

try:
    from ntpath import isreserved
except ImportError:  # Python 3.10–3.12
    from pathlib import PureWindowsPath

    def isreserved(part):
        return PureWindowsPath(part).is_reserved()


def checked_archives(downloads, target):
    if target == "v4":
        directory = downloads / "metapack-authoring-kit"
        root = "ikasan-metapack-authoring-kit"
        names = [f"{root}-part{number}.zip" for number in (1, 2)]
        sums = directory / "SHA256SUMS.txt"
    else:
        directory = downloads / "metapack-authoring-kit-v5"
        root = "ikasan5-metapack-authoring-kit"
        names = [root + ".zip"]
        sums = directory / (root + ".zip.sha256")

    # Derive paths from the selected target, never from a checksum file.
    expected = sums.read_text(encoding="utf-8").splitlines()
    if len(expected) != len(names):
        raise ValueError(f"Expected {len(names)} checksums in {sums}. Restore it from the same revision as the ZIPs.")
    archives = [directory / name for name in names]
    for path in archives:
        digest = hashlib.sha256()
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        if digest.hexdigest() + "  " + path.name not in expected:
            raise ValueError(f"SHA-256 mismatch for {path}. Restore the ZIPs and checksums from the same revision.")
    return root, archives


def unpack(downloads, target, destination):
    if destination.exists():
        raise ValueError(f"{destination} already exists. Choose a new folder to preserve existing work.")
    root, archives = checked_archives(downloads, target)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as temporary:
        seen = set()
        for path in archives:
            with zipfile.ZipFile(path) as archive:
                for name in archive.namelist():
                    if (not name.startswith(root + "/") or "\\" in name or ":" in name
                            or any(not part or part.endswith((" ", ".")) or isreserved(part)
                                   for part in name.split("/"))):
                        raise ValueError(f"Unexpected path in {path.name}: {name}")
                    if name.casefold() in seen:
                        raise ValueError(f"Duplicate file in {path.name}: {name}")
                    seen.add(name.casefold())
                archive.extractall(temporary)
        kit = Path(temporary) / root
        receipt = json.loads((kit / "build-receipt.json").read_text(encoding="utf-8"))
        version = "4.1.6" if target == "v4" else "5.1.0"
        if (receipt.get("ikasanVersion") != version or receipt.get("generatorApiVersion") != 8
                or not receipt.get("pluginIncluded") or not receipt.get("validation", "").startswith("PASS:")):
            raise ValueError(f"Expected a verified Ikasan {version} API 8 kit with its matching plugin.")
        kit.rename(destination)
    return receipt


def verify(destination, args):
    command = [sys.executable, "-B", "verify.py"]
    if args.maven:
        command.extend(["--maven", args.maven])
    if args.inventory_only:
        command.append("--inventory-only")
    return subprocess.run(command, cwd=destination).returncode == 0


def upgrade(downloads, args, destination):
    """Verify in a sibling before switching. Preserve the entire old kit, including work/."""
    previous = destination / "build-receipt.json"
    if (destination.is_symlink() or not previous.is_file() or previous.is_symlink()
            or Path.cwd().resolve().is_relative_to(destination.resolve())
            or downloads.resolve().is_relative_to(destination.resolve())
            or not (destination / "inventory.json").is_file()
            or not (destination / "starter").is_dir()):
        raise ValueError("Use --upgrade only on an existing extracted kit. Choose a new path for a fresh kit.")
    old = json.loads(previous.read_text(encoding="utf-8"))
    version = "4.1.6" if args.target == "v4" else "5.1.0"
    if not isinstance(old, dict) or old.get("ikasanVersion") != version:
        raise ValueError("The existing kit targets a different runtime. Prepare a separate folder.")
    with tempfile.TemporaryDirectory(prefix="kit-", dir=destination.parent) as temp:
        candidate = Path(temp) / "new"
        receipt = unpack(downloads, args.target, candidate)
        if not verify(candidate, args):
            raise ValueError("The new kit failed verification. The existing kit is unchanged.")
        backup = Path(tempfile.mkdtemp(prefix=destination.name + "-previous-", dir=destination.parent)) / "kit"
        destination.rename(backup)
        try:
            candidate.rename(destination)
        except BaseException:
            if not destination.exists():
                backup.rename(destination)
            raise
    print("Previous kit and all local work preserved at", backup)
    print("Re-provision any private dependencies in the new work repository before building your pack.")
    return receipt


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=("v4", "v5"))
    parser.add_argument("destination", type=Path, help="New, short path outside the checkout, e.g. C:\\ik5")
    parser.add_argument("--maven", help="Path to Maven 3.x (3.8.6 or newer) running on JDK 17.")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--inventory-only", action="store_true", help="Check the files without running Maven.")
    mode.add_argument("--upgrade", action="store_true",
                      help="Verify a new kit first, then move the previous kit and all its work to a sibling backup.")
    args = parser.parse_args()
    destination = args.destination.absolute()
    downloads = Path(__file__).resolve().parent
    if args.upgrade:
        receipt = upgrade(downloads, args, destination)
    else:
        receipt = unpack(downloads, args.target, destination)
        if not verify(destination, args):
            sys.exit(f"Verification failed. Correct the error and retry with python verify.py in {destination}.")
    print(f"Verified download for Ikasan {receipt['ikasanVersion']}, generator API 8. "
          f"Studio base {receipt.get('studioCommit') or 'unavailable'}", flush=True)
    destination = destination.resolve()
    print("Kit folder:", destination)
    if not args.inventory_only:
        repository = destination / "work" / "maven-repository"
        print("Maven local repository for the pack:", repository)
        if (destination / "configure_maven.py").is_file():
            print("In starter/ or a configured pack root on JDK 17: mvn clean package")
            print("For the full pack checks: mvn clean verify")
            print("Maintainers can preview setup for an existing pack from its root:")
            print(f'python "{destination / "configure_maven.py"}" .')
            print("Review before adding --apply. See", destination / "docs/MAVEN_SETUP.md")
        else:
            print(f'mvn -o -nsu "-Dmaven.repo.local={repository}" clean verify')
        application = destination / "work/application-maven-repository"
        if application.is_dir():
            print(f'Application verifier cache with source-root plugin: --repository "{application}"')
            print("For initial application provisioning use --resolve --check-offline with approved Maven settings.")
    runner = destination / "verify_application.py"
    if runner.is_file():
        preview = destination.with_name(destination.name + "-preview")
        print("For a separate application build and delivery check, see", destination / "docs/APPLICATION_ACCEPTANCE.md")
        print("Preview the public workspace without resolving application dependencies")
        print(f'python "{runner}" --generate-only --output "{preview}"')


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, zipfile.BadZipFile) as error:
        sys.exit("Kit preparation failed: " + str(error))
