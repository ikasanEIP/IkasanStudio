"""Standard-library helpers shared by the built-in file check and trusted external probes."""
import base64
import http.client
import json
import os
from pathlib import Path
import time
from urllib.parse import quote

from .distribution import check


class BindingError(ValueError):
    """The running component failed the fixture's configuration assertion."""

    def __init__(self, message: str) -> None:
        super().__init__(message)


def status_path(module, context=None, path=None):
    """Only allow a path on the loopback listener. Never forward credentials to a supplied host."""
    name = quote(module, safe="")
    if path is None:
        prefix = "/" + name if context is None else context.rstrip("/")
        path = prefix + "/rest/moduleControl/" + name
    check(path.startswith("/") and not path.startswith("//") and path.isascii()
          and all(32 < ord(c) < 127 and c not in "?#\\" for c in path),
          "Supply a URL-encoded local REST path beginning with /, without a host or query.")
    return path


def _authorization(mode):
    if mode == "none":
        return {}
    if mode == "bearer":
        token = os.environ.get("STUDIO_PROBE_BEARER")
        check(token and token.isascii() and token.isprintable() and not any(c.isspace() for c in token),
              "Set STUDIO_PROBE_BEARER for bearer authentication")
        return {"Authorization": "Bearer " + token}
    check(mode == "basic", "Unsupported probe authentication mode")
    user = os.environ.get("STUDIO_PROBE_USERNAME")
    password = os.environ.get("STUDIO_PROBE_PASSWORD")
    if user is None and password is None:
        user = password = "admin"  # Local public sample.
    check(user and ":" not in user and password is not None,
          "Set STUDIO_PROBE_USERNAME and STUDIO_PROBE_PASSWORD together")
    encoded = base64.b64encode(f"{user}:{password}".encode()).decode("ascii")
    return {"Authorization": "Basic " + encoded}


def module_running(*, port=None, module=None, flow=None, path=None, auth=None):
    """Check a named flow. The verifier passes these options to external probes via their environment."""
    module = module or os.environ["STUDIO_MODULE_NAME"]
    flow = flow or os.environ["STUDIO_FLOW_NAME"]
    path = status_path(module, path=path or os.environ.get("STUDIO_STATUS_PATH"))
    headers = _authorization(auth or os.environ.get("STUDIO_PROBE_AUTH", "basic"))
    connection = http.client.HTTPConnection("127.0.0.1", int(port or os.environ["STUDIO_PORT"]), timeout=3)
    try:
        connection.request("GET", path, headers={**headers, "Accept": "application/json"})
        response = connection.getresponse()
        check(response.status not in (401, 403), f"Module status returned HTTP {response.status}. Check probe credentials.")
        if response.status != 200:
            return False
        try:
            data = json.load(response)
        except (UnicodeError, ValueError):
            raise ValueError("Expected JSON from the module status endpoint. Check the REST path.") from None
        check(isinstance(data, dict) and isinstance(data.get("flows"), list),
              "Expected module status JSON with a flows list. Check the REST path.")
        matches = [item for item in data["flows"] if isinstance(item, dict) and item.get("name") == flow]
        return data.get("name") == module and len(matches) == 1 and matches[0].get("state") == "running"
    except (OSError, http.client.HTTPException):
        return False
    finally:
        connection.close()


def validate_settings(expected):
    check(isinstance(expected, dict) and expected and all(
        isinstance(key, str) and key.strip() and type(value) in (str, int, float, bool)
        for key, value in expected.items()), "Expected a non-empty object of named scalar settings")


def configuration_matches(observed, expected):
    """Compare selected effective settings from the running component, preserving JSON scalar types."""
    validate_settings(expected)
    return isinstance(observed, dict) and all(
        type(observed.get(key)) is type(value) and observed[key] == value for key, value in expected.items())


def readiness(instance, observed, expected):
    """Call after verifying flow state. The instance ID must be observed in the running application."""
    check(isinstance(instance, str) and instance.strip(), "Expected an observed instance ID")
    return dict(ready=True, instance=instance, configurationVerified=configuration_matches(observed, expected))


def delivery(observed, token=None):
    """Call after the fixture's business assertions. Only report a correlation read from actual output."""
    expected = token if token is not None else os.environ["STUDIO_TOKEN"]
    check(expected and observed == expected, "Receipt payload mismatch")
    return dict(delivered=True, correlation=observed)


def read_receipt(path, *, timeout=None, while_waiting=None):
    """Read an atomically published receipt. A custom probe can use this with any file format."""
    deadline = time.monotonic() + (timeout if timeout is not None else max(0, float(os.environ["STUDIO_TIMEOUT"]) - 0.5))
    path = Path(path)
    while not path.is_file():
        if while_waiting:
            while_waiting()
        remaining = deadline - time.monotonic()
        check(remaining > 0, "Timed out waiting for " + path.name)
        time.sleep(min(0.5, remaining))
    return path.read_bytes()
