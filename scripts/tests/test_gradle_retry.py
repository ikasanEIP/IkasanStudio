import importlib.util
import pathlib
import sys
import unittest
from contextlib import redirect_stdout
from io import StringIO
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location("retry", pathlib.Path(__file__).resolve().parents[1] / "ci-gradle.py")
retry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retry)

RATE_LIMIT = """FAILURE: Build failed with an exception.
* What went wrong:
A problem occurred configuring root project 'ikasanstudio'.
> Could not resolve all dependencies for configuration 'classpath'.
   > Could not resolve org.jetbrains.kotlin:kotlin-util-klib-metadata:2.4.21.
      > Could not get resource 'https://plugins.gradle.org/m2/org/jetbrains/kotlin/kotlin-util-klib-metadata/2.4.21/kotlin-util-klib-metadata-2.4.21.pom'.
         > Could not GET 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-util-klib-metadata/2.4.21/kotlin-util-klib-metadata-2.4.21.pom'.
            > Received status code 429 from server: Too Many Requests
BUILD FAILED in 1m 6s
"""


class GradleRetryTest(unittest.TestCase):
    def test_maven_central_configuration_rate_limit_is_retryable(self):
        self.assertTrue(retry.is_configuration_rate_limit(RATE_LIMIT))

    def test_process_output_is_streamed_and_exit_status_preserved(self):
        command = (sys.executable, "-c", "import sys; print(sys.argv[1:], flush=True); print('stderr', file=sys.stderr); sys.exit(7)")
        arguments = ["-p", "headless", "test", "-Pexample=two words"]
        with patch.object(retry, "COMMAND", command), redirect_stdout(StringIO()) as streamed:
            status, output = retry.run_gradle(arguments)
        self.assertEqual(status, 7)
        self.assertEqual(output.splitlines(), [str(arguments), "stderr"])
        self.assertEqual(output, streamed.getvalue())

    def test_success_does_not_retry(self):
        run = Mock(return_value=(0, "BUILD SUCCESSFUL"))
        sleep = Mock()
        self.assertEqual(retry.run_with_retry(run, sleep), 0)
        run.assert_called_once()
        sleep.assert_not_called()

    def test_transient_rate_limit_retries_and_requires_actual_success(self):
        run = Mock(side_effect=[(1, RATE_LIMIT), (0, "BUILD SUCCESSFUL")])
        sleep = Mock()
        self.assertEqual(retry.run_with_retry(run, sleep), 0)
        self.assertEqual(run.call_count, 2)
        sleep.assert_called_once_with(60)

    def test_persistent_rate_limit_fails_after_bounded_attempts(self):
        run = Mock(return_value=(1, RATE_LIMIT))
        sleep = Mock()
        self.assertEqual(retry.run_with_retry(run, sleep), 1)
        self.assertEqual(run.call_count, 3)
        self.assertEqual([call[0][0] for call in sleep.call_args_list], [60, 120])

    def test_unrelated_errors_never_retry(self):
        for output in ("Execution failed for task ':test'. There were failing tests.",
                       "Execution failed for task ':compileJava'.", "No space left on device",
                       RATE_LIMIT.replace("429", "404"),
                       RATE_LIMIT.replace("repo.maven.apache.org", "some.other.host"),
                       RATE_LIMIT.replace("A problem occurred configuring root project", "Execution failed for task"),
                       "> Task :test FAILED\n" + RATE_LIMIT):
            with self.subTest(output=output):
                run = Mock(return_value=(7, output))
                sleep = Mock()
                self.assertEqual(retry.run_with_retry(run, sleep), 7)
                run.assert_called_once()
                sleep.assert_not_called()

    def test_real_failure_after_retry_is_not_masked(self):
        run = Mock(side_effect=[(1, RATE_LIMIT), (2, "Execution failed for task ':test'.")])
        sleep = Mock()
        self.assertEqual(retry.run_with_retry(run, sleep), 2)
        self.assertEqual(run.call_count, 2)
        sleep.assert_called_once_with(60)


if __name__ == "__main__":
    unittest.main()
