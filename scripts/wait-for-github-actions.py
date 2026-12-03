#!/usr/bin/env python3
"""Fail-closed Travis quality gate for the automated GitHub Actions workflows."""

import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

REQUIRED_WORKFLOWS = ("build.yml", "codeql-analysis.yml")
POLL_SECONDS = 90
WAIT_SECONDS = 20 * 60


def context(env):
    repo = env.get("TRAVIS_REPO_SLUG", "")
    branch = env.get("TRAVIS_BRANCH", "")
    event = env.get("TRAVIS_EVENT_TYPE", "")
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo) or branch != "main":
        raise ValueError("The GitHub quality gate requires a repository and main branch (or PR targeting main).")
    if event == "pull_request":
        sha = env.get("TRAVIS_PULL_REQUEST_SHA", "")
        pr = env.get("TRAVIS_PULL_REQUEST", "")
        if not pr.isdigit():
            raise ValueError("Missing Travis pull request number.")
        head_repo = env.get("TRAVIS_PULL_REQUEST_SLUG", "")
        head_branch = env.get("TRAVIS_PULL_REQUEST_BRANCH", "")
        if not head_repo or not head_branch:
            raise ValueError("Missing Travis pull request source identity.")
    elif event == "push":
        sha = env.get("TRAVIS_COMMIT", "")
        pr, head_repo, head_branch = None, repo, branch
    else:
        raise ValueError("The GitHub quality gate supports push and pull_request builds only.")
    if not re.fullmatch(r"[0-9a-fA-F]{40}", sha):
        raise ValueError("Missing or invalid Travis commit SHA.")
    return repo, event, sha.lower(), pr, head_repo, head_branch


def github_json(path, params=None, token=None):
    url = "https://api.github.com" + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "IkasanStudio-Travis-Quality-Gate",
               "X-GitHub-Api-Version": "2022-11-28"}
    if token:
        headers["Authorization"] = "Bearer " + token
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=20) as response:
        return json.load(response)


def latest_matching_run(runs, event, sha, pr, head_repo, head_branch):
    matching = []
    for run in runs:
        if (run.get("event") != event or run.get("head_sha", "").lower() != sha
                or run.get("head_branch") != head_branch):
            continue
        if (run.get("head_repository") or {}).get("full_name", "").lower() != head_repo.lower():
            continue
        if pr is not None:
            # GitHub can omit the PR association for fork runs. Do not accept an
            # explicitly different PR. Both required workflows target main only.
            associations = run.get("pull_requests") or []
            if associations and not any(str(item.get("number")) == pr and
                                        item.get("base", {}).get("ref") == "main"
                                        for item in associations):
                continue
        matching.append(run)
    return max(matching, key=lambda run: (run.get("run_number", 0), run.get("run_attempt", 0)), default=None)


def run_result(run):
    if run is None:
        return "waiting for matching run", False, False
    if run.get("status") != "completed":
        return run.get("status", "unknown status"), False, False
    conclusion = run.get("conclusion")
    return str(conclusion), conclusion == "success", conclusion != "success"


def wait_for_workflows(build, fetch, wait_seconds=WAIT_SECONDS, poll_seconds=POLL_SECONDS,
                       clock=time.monotonic, sleep=time.sleep):
    repo, event, sha, pr, head_repo, head_branch = build
    deadline = clock() + wait_seconds
    print("Checking GitHub Actions for {} {} {}".format(repo, event, sha), flush=True)
    while True:
        all_success = True
        for workflow in REQUIRED_WORKFLOWS:
            try:
                data = fetch("/repos/{}/actions/workflows/{}/runs".format(repo, workflow),
                             {"head_sha": sha, "event": event, "per_page": 100})
                run = latest_matching_run(data["workflow_runs"], event, sha, pr, head_repo, head_branch)
                status, success, failed = run_result(run)
                link = (run or {}).get("html_url", "")
                print("  {}: {} {}".format(workflow, status, link), flush=True)
                if failed:
                    print("GitHub Actions quality gate failed.", flush=True)
                    return 1
                all_success = all_success and success
            except (OSError, ValueError, KeyError, TypeError) as failure:
                # A missing run, a transient network problem or an API limit can
                # never count as a pass. Retry within the same bounded deadline.
                print("  {}: could not confirm status ({})".format(workflow, type(failure).__name__), flush=True)
                all_success = False
        if all_success:
            print("All required GitHub Actions workflows passed.", flush=True)
            return 0
        remaining = deadline - clock()
        if remaining <= 0:
            print("GitHub Actions quality gate timed out; success could not be confirmed.", flush=True)
            return 1
        sleep(min(poll_seconds, remaining))


def main():
    try:
        build = context(os.environ)
    except ValueError as failure:
        print(str(failure), file=sys.stderr)
        return 1
    token = os.environ.get("GITHUB_ACTIONS_READ_TOKEN")
    return wait_for_workflows(build, lambda path, params: github_json(path, params, token))


if __name__ == "__main__":
    sys.exit(main())
