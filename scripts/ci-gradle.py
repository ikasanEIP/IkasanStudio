#!/usr/bin/env python3
"""Run Gradle in CI, retrying only Maven Central rate limits before any tasks start."""

import re
import subprocess
import sys
import time

COMMAND = ("./gradlew", "--console=plain")
BACKOFF_SECONDS = (60, 120)
MAVEN_CENTRAL_REQUEST = re.compile(r"Could not (?:GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^']+'")


def is_configuration_rate_limit(output):
    """Match the failure before tasks run; do not retry compilation or test failures."""
    if "A problem occurred configuring root project" not in output:
        return False
    if "Could not resolve all dependencies for configuration" not in output:
        return False
    if re.search(r"(?m)^\s*> Task :", output):
        return False
    # Gradle reports its actual HTTP request (including redirects) immediately
    # before the HTTP status. Require both, not merely a generic 429 in the log.
    lines = output.splitlines()
    return any(MAVEN_CENTRAL_REQUEST.search(previous) and
               "Received status code 429 from server: Too Many Requests" in current
               for previous, current in zip(lines, lines[1:]))


def run_gradle(arguments):
    output = []
    with subprocess.Popen([*COMMAND, *arguments], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, encoding="utf-8", errors="replace") as process:
        for line in process.stdout:
            print(line, end="", flush=True)
            output.append(line)
        return process.wait(), "".join(output)


def run_with_retry(run, sleep=time.sleep):
    for attempt in range(len(BACKOFF_SECONDS) + 1):
        print("Gradle attempt {}/{}".format(attempt + 1, len(BACKOFF_SECONDS) + 1), flush=True)
        status, output = run()
        if status == 0:
            return 0
        if not is_configuration_rate_limit(output):
            return status
        if attempt == len(BACKOFF_SECONDS):
            print("Maven Central rate limit persists; failing this step.", flush=True)
            return status
        delay = BACKOFF_SECONDS[attempt]
        print("Maven Central returned HTTP 429 during Gradle configuration; retrying in {} seconds."
              .format(delay), flush=True)
        sleep(delay)


if __name__ == "__main__":
    if not sys.argv[1:]:
        sys.exit("Usage: ci-gradle.py [Gradle options] <task> ...")
    sys.exit(run_with_retry(lambda: run_gradle(sys.argv[1:])))
