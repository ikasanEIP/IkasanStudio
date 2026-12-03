import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("gate", pathlib.Path(__file__).resolve().parents[1] / "wait-for-github-actions.py")
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)
SHA = "a" * 40
REPO = "ikasanEIP/IkasanStudio"
BUILD = (REPO, "push", SHA, None, REPO, "main")


def run(conclusion="success", status="completed", **kwargs):
    return dict({"event": "push", "head_sha": SHA, "head_branch": "main",
                 "head_repository": {"full_name": REPO}, "status": status,
                 "conclusion": conclusion, "run_number": 1, "run_attempt": 1}, **kwargs)


class GateTest(unittest.TestCase):
    def test_both_workflows_must_have_succeeded(self):
        def fetch(path, params):
            self.assertEqual(params["head_sha"], SHA)
            self.assertEqual(params["event"], "push")
            return {"workflow_runs": [run()]}
        self.assertEqual(gate.wait_for_workflows(BUILD, fetch, 0), 0)

    def test_any_nonsuccess_conclusion_fails(self):
        for conclusion in ("failure", "cancelled", "skipped", "timed_out", "neutral", None):
            with self.subTest(conclusion=conclusion):
                def fetch(path, params):
                    return {"workflow_runs": [run(conclusion if "codeql" in path else "success")]}
                self.assertEqual(gate.wait_for_workflows(BUILD, fetch, 0), 1)

    def test_missing_pending_and_api_errors_never_pass(self):
        for runs in ([], [run(None, "in_progress")], [run(head_sha="b" * 40)],
                     [run(event="pull_request")], [run(head_branch="feature")]):
            with self.subTest(runs=runs):
                self.assertEqual(gate.wait_for_workflows(BUILD, lambda *args: {"workflow_runs": runs}, 0), 1)
        def unavailable(*args):
            raise OSError("network unavailable")
        self.assertEqual(gate.wait_for_workflows(BUILD, unavailable, 0), 1)

    def test_latest_attempt_wins_and_previous_success_cannot_hide_failure(self):
        runs = [run(), run("failure", run_number=2), run("cancelled", run_number=2, run_attempt=2)]
        self.assertEqual(gate.latest_matching_run(runs, *BUILD[1:])["conclusion"], "cancelled")

    def test_wait_rechecks_until_required_runs_finish(self):
        elapsed = [0]
        def fetch(*args):
            return {"workflow_runs": [run()] if elapsed[0] else []}
        def sleep(seconds):
            elapsed[0] += seconds
        self.assertEqual(gate.wait_for_workflows(BUILD, fetch, 10, 2, lambda: elapsed[0], sleep), 0)
        self.assertEqual(elapsed[0], 2)

    def test_pr_uses_source_commit_and_rejects_an_explicitly_different_pr(self):
        ctx = gate.context({"TRAVIS_REPO_SLUG": REPO, "TRAVIS_BRANCH": "main", "TRAVIS_EVENT_TYPE": "pull_request",
                            "TRAVIS_COMMIT": "b" * 40, "TRAVIS_PULL_REQUEST_SHA": SHA,
                            "TRAVIS_PULL_REQUEST": "42", "TRAVIS_PULL_REQUEST_SLUG": "contributor/IkasanStudio",
                            "TRAVIS_PULL_REQUEST_BRANCH": "feature"})
        self.assertEqual(ctx[2], SHA)
        good = run(event="pull_request", head_branch="feature", head_repository={"full_name": "contributor/IkasanStudio"},
                   pull_requests=[{"number": 42, "base": {"ref": "main"}}])
        wrong = dict(good, run_number=2, pull_requests=[{"number": 43, "base": {"ref": "main"}}])
        self.assertEqual(gate.latest_matching_run([wrong, good], *ctx[1:]), good)
        # Fork runs may omit the association, but must still match the exact head repository, branch and SHA.
        fork = dict(good, pull_requests=[])
        self.assertEqual(gate.latest_matching_run([fork], *ctx[1:]), fork)
        self.assertIsNone(gate.latest_matching_run([dict(fork, head_repository={"full_name": "unrelated/IkasanStudio"})], *ctx[1:]))

    def test_unrecognised_event_or_missing_context_fails_closed(self):
        with self.assertRaises(ValueError):
            gate.context({})
        with self.assertRaises(ValueError):
            gate.context({"TRAVIS_REPO_SLUG": REPO, "TRAVIS_BRANCH": "main", "TRAVIS_EVENT_TYPE": "api", "TRAVIS_COMMIT": SHA})


if __name__ == "__main__":
    unittest.main()
