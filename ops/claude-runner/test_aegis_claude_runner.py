"""Hermetic tests of the Claude Code host runner against a stand-in CLI; no login, network or real CLI is used.

Process and socket tests need a POSIX host (the Aegis VM); request checks and the command line run anywhere.
"""
import json
import os
from pathlib import Path
import socket
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

import aegis_claude_runner as runner

POSIX = os.name == "posix"
UNIX_SOCKETS = hasattr(socket, "AF_UNIX") and POSIX

FAKE_CLI = """#!{python}
import json, os, sys, time
record = {record!r}
args = sys.argv[1:]
here = os.path.dirname(os.path.abspath(__file__))
if args == ["--version"]:
    updated = os.path.exists(os.path.join(here, "updated"))
    print("2.1.400 (Claude Code)" if updated else "2.1.346 (Claude Code)")
    sys.exit(0)
if args == ["auth", "status"]:
    signed_out = os.path.exists(os.path.join(here, "signed-out"))
    print(json.dumps({{"loggedIn": not signed_out, "email": "owner@example.org", "orgName": "Owner",
                      "loginExpiresAt": None if signed_out else "2027-01-09T06:24:58.779Z"}}))
    sys.exit(1 if signed_out else 0)
if args == ["update"]:
    with open(os.path.join(here, "update-starts"), "a") as starts:
        starts.write("x")
    while os.path.exists(os.path.join(here, "hold-update")):
        time.sleep(0.05)
    if os.path.exists(os.path.join(here, "fail-update")):
        sys.exit(1)
    open(os.path.join(here, "updated"), "w").close()
    sys.exit(0)
model = args[args.index("--model") + 1]
system_file = args[args.index("--system-prompt-file") + 1]
with open(system_file, encoding="utf-8") as stream:
    system = stream.read()
entry = {{"args": args, "env": sorted(os.environ), "cwd": os.getcwd(), "cwdEntries": os.listdir("."),
          "prompt": sys.stdin.read(), "system": system, "pid": os.getpid(),
          "maxOutputTokens": os.environ.get("CLAUDE_CODE_MAX_OUTPUT_TOKENS")}}
with open(record, "w", encoding="utf-8") as stream:
    json.dump(entry, stream)
if model == "slow":
    time.sleep(60)
if model == "fails":
    sys.stderr.write("Not logged in")
    sys.exit(1)
print(json.dumps({{"type": "result", "subtype": "success", "is_error": False, "result": "ok",
                  "structured_output": {{"status": "ok"}}}}))
"""


def request(**overrides):
    fields = {"protocol": 1, "model": "claude-sonnet-5", "systemPrompt": "You classify documents.",
              "prompt": "Classify this.", "jsonSchema": {"type": "object"}, "effort": "low", "maxTurns": 3,
              "maxOutputTokens": 2048, "timeoutSeconds": 30}
    fields.update(overrides)
    return {key: value for key, value in fields.items() if value is not ...}


class ValidationTest(unittest.TestCase):
    def test_accepts_a_complete_request(self):
        call = runner.validate(json.dumps(request()))
        self.assertEqual("claude-sonnet-5", call["model"])
        self.assertEqual(2048, call["maxOutputTokens"])

    def test_accepts_the_family_aliases_that_select_the_newest_model(self):
        for alias in ("opus", "sonnet", "haiku"):
            self.assertEqual(alias, runner.validate(json.dumps(request(model=alias)))["model"])

    def test_optional_schema_and_effort_may_be_null(self):
        call = runner.validate(json.dumps(request(jsonSchema=None, effort=None)))
        self.assertIsNone(call["jsonSchema"])
        self.assertIsNone(call["effort"])

    def test_rejects_anything_outside_protocol_1(self):
        invalid = [
            "not json", "[]", json.dumps(request(protocol=2)), json.dumps(request(extraFlags=["--verbose"])),
            json.dumps(request(model="--dangerously-skip-permissions")), json.dumps(request(model="a b")),
            json.dumps(request(effort="extreme")), json.dumps(request(jsonSchema="{}")),
            json.dumps(request(maxTurns=True)), json.dumps(request(maxTurns=0)), json.dumps(request(maxTurns=11)),
            json.dumps(request(timeoutSeconds=901)), json.dumps(request(maxOutputTokens="2048")),
            json.dumps(request(prompt=" ")), json.dumps(request(systemPrompt=None)),
            json.dumps(request(prompt=...)), json.dumps(request(prompt="a\x00b")),
            json.dumps(request(jsonSchema={"description": "x" * (runner.MAX_SCHEMA + 1)})),
        ]
        for raw in invalid:
            with self.subTest(raw=raw[:60]), self.assertRaises(runner.Rejected):
                runner.validate(raw)


class MaintenanceRequestTest(unittest.TestCase):
    def test_tells_maintenance_from_model_calls(self):
        self.assertIsNone(runner.maintenance_operation(json.dumps(request())))
        for operation in ("status", "update"):
            raw = json.dumps({"protocol": 1, "operation": operation})
            self.assertEqual(operation, runner.maintenance_operation(raw))

    def test_rejects_unknown_operations_and_any_argument(self):
        for invalid in [{"protocol": 1, "operation": "login"}, {"protocol": 1, "operation": None},
                        {"protocol": 2, "operation": "status"}, {"operation": "status"},
                        {"protocol": 1, "operation": ["update"]},
                        {"protocol": 1, "operation": "update", "version": "1.0.0"}, request(operation="status")]:
            with self.subTest(request=invalid), self.assertRaises(runner.Rejected):
                runner.maintenance_operation(json.dumps(invalid))


class CommandTest(unittest.TestCase):
    def test_command_line_is_locked_down(self):
        call = runner.validate(json.dumps(request(systemPrompt="--dangerously-skip-permissions")))
        args = runner.command("/opt/claude", call, "/tmp/work/system-prompt.txt")
        self.assertEqual(["/opt/claude", "-p", "--output-format", "json", "--model", "claude-sonnet-5"], args[:6])
        self.assertEqual("", args[args.index("--tools") + 1])
        for flag in ["--restricted", "--safe-mode", "--strict-mcp-config", "--disable-slash-commands",
                     "--no-session-persistence"]:
            self.assertIn(flag, args)
        self.assertEqual("dontAsk", args[args.index("--permission-mode") + 1])
        self.assertEqual("3", args[args.index("--max-turns") + 1])
        self.assertEqual("/tmp/work/system-prompt.txt", args[args.index("--system-prompt-file") + 1])
        self.assertEqual('{"type":"object"}', args[args.index("--json-schema") + 1])
        self.assertEqual("low", args[args.index("--effort") + 1])
        self.assertNotIn("--dangerously-skip-permissions", args)
        self.assertFalse(any(arg in args for arg in ["--mcp-config", "--settings", "--allowedTools", "--add-dir"]))

    def test_optional_flags_are_omitted(self):
        call = runner.validate(json.dumps(request(jsonSchema=None, effort=None)))
        args = runner.command("/opt/claude", call, "/tmp/s")
        self.assertNotIn("--json-schema", args)
        self.assertNotIn("--effort", args)

    def test_environment_carries_no_inherited_secrets(self):
        call = runner.validate(json.dumps(request()))
        with patch.dict(os.environ, {"ANTHROPIC_API_KEY": "sk-ant-api03-x", "AEGIS_DB_PASSWORD": "x",
                                     "HOME": "/home/aegis-agent"}):
            env = runner.environment(call)
        self.assertEqual("/home/aegis-agent", env["HOME"])
        self.assertEqual("2048", env["CLAUDE_CODE_MAX_OUTPUT_TOKENS"])
        self.assertNotIn("ANTHROPIC_API_KEY", env)
        self.assertFalse(any(name.startswith("AEGIS_") for name in env))


class FakeCliCase(unittest.TestCase):
    """Installs the stand-in CLI; the tests live in the subclasses."""

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        self.record = root / "record.json"
        self.cli = root / "claude"
        self.cli.write_text(FAKE_CLI.format(python=sys.executable, record=str(self.record)), encoding="utf-8")
        self.cli.chmod(0o755)

    def call(self, **overrides):
        return runner.validate(json.dumps(request(**overrides)))

    def recorded(self):
        return json.loads(self.record.read_text(encoding="utf-8"))

    def assertProcessGone(self, pid):
        for _ in range(50):
            try:
                os.kill(pid, 0)
            except ProcessLookupError:
                return
            time.sleep(0.1)
        self.fail(f"process {pid} is still running")


@unittest.skipUnless(POSIX, "starts processes in their own session; runs on the Aegis VM")
class ExecutionTest(FakeCliCase):
    def test_runs_the_cli_in_an_empty_directory_with_prompt_on_stdin(self):
        response = runner.execute(str(self.cli), self.call())
        self.assertEqual("completed", response["status"])
        self.assertEqual(0, response["exitCode"])
        self.assertEqual("ok", json.loads(response["stdout"])["result"])
        seen = self.recorded()
        self.assertEqual("Classify this.", seen["prompt"])
        self.assertEqual("You classify documents.", seen["system"])
        self.assertEqual([], seen["cwdEntries"])
        self.assertEqual("2048", seen["maxOutputTokens"])
        self.assertNotIn("ANTHROPIC_API_KEY", seen["env"])
        self.assertFalse(Path(seen["cwd"]).exists(), "the working directory is removed afterwards")

    def test_cli_failures_are_returned_as_output(self):
        response = runner.execute(str(self.cli), self.call(model="fails"))
        self.assertEqual("completed", response["status"])
        self.assertEqual(1, response["exitCode"])
        self.assertEqual("Not logged in", response["stderr"])

    def test_overdue_cli_is_stopped(self):
        started = time.monotonic()
        response = runner.execute(str(self.cli), self.call(model="slow", timeoutSeconds=1))
        self.assertEqual("timeout", response["status"])
        self.assertLess(time.monotonic() - started, 10)
        self.assertProcessGone(self.recorded()["pid"])

    def test_missing_cli_is_reported(self):
        response = runner.execute(str(self.cli) + "-missing", self.call())
        self.assertEqual("cli_unavailable", response["status"])


@unittest.skipUnless(POSIX, "starts processes in their own session; runs on the Aegis VM")
class MaintenanceTest(FakeCliCase):
    def flag(self, name):
        path = Path(self.temp.name) / name
        path.touch()
        return path

    def finished_update(self, maintenance):
        for _ in range(100):
            update = maintenance.status()["cli"]["update"]
            if update["state"] != "running":
                return update
            time.sleep(0.05)
        self.fail("the update did not finish")

    def test_status_reports_version_and_sign_in_without_the_account(self):
        response = runner.Maintenance(str(self.cli)).status()
        self.assertEqual({"status": "completed", "cli": {
            "version": "2.1.346", "loggedIn": True, "loginExpiresAt": "2027-01-09T06:24:58.779Z", "update": None}},
            response)
        self.assertNotIn("example.org", json.dumps(response))

    def test_status_reports_a_signed_out_cli(self):
        self.flag("signed-out")
        cli = runner.Maintenance(str(self.cli)).status()["cli"]
        self.assertIs(False, cli["loggedIn"])
        self.assertIsNone(cli["loginExpiresAt"])

    def test_update_runs_once_in_the_background_and_reports_both_versions(self):
        hold = self.flag("hold-update")
        maintenance = runner.Maintenance(str(self.cli))
        self.assertEqual("running", maintenance.start_update()["cli"]["update"]["state"])
        self.assertEqual("running", maintenance.start_update()["cli"]["update"]["state"])
        hold.unlink()
        update = self.finished_update(maintenance)
        self.assertEqual(("succeeded", "2.1.346", "2.1.400"),
                         (update["state"], update["fromVersion"], update["toVersion"]))
        self.assertEqual("x", (Path(self.temp.name) / "update-starts").read_text())

    def test_failed_and_overdue_updates_are_reported_and_can_be_repeated(self):
        fail = self.flag("fail-update")
        maintenance = runner.Maintenance(str(self.cli))
        maintenance.start_update()
        self.assertEqual("failed", self.finished_update(maintenance)["state"])
        fail.unlink()
        maintenance.start_update()
        self.assertEqual("succeeded", self.finished_update(maintenance)["state"])
        self.flag("hold-update")
        overdue = runner.Maintenance(str(self.cli), update_timeout=0.3)
        overdue.start_update()
        self.assertEqual("failed", self.finished_update(overdue)["state"])

    def test_missing_cli_is_reported(self):
        maintenance = runner.Maintenance(str(self.cli) + "-missing")
        self.assertEqual("cli_unavailable", maintenance.status()["status"])
        self.assertEqual("cli_unavailable", maintenance.start_update()["status"])


@unittest.skipUnless(UNIX_SOCKETS, "needs Unix sockets; runs on the Aegis VM")
class ServerTest(FakeCliCase):
    def start(self, max_concurrent=2):
        self.socket_path = os.path.join(self.temp.name, "runner.sock")
        server = runner.Server(self.socket_path, str(self.cli), max_concurrent)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)

    def connect(self, **overrides):
        client = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        client.connect(self.socket_path)
        client.sendall((json.dumps(request(**overrides)) + "\n").encode("utf-8"))
        return client

    @staticmethod
    def answer(client):
        data = b""
        while True:
            chunk = client.recv(65536)
            if not chunk:
                break
            data += chunk
        client.close()
        return json.loads(data)

    def wait_for_record(self):
        for _ in range(100):
            if self.record.exists() and self.record.stat().st_size > 0:
                return self.recorded()
            time.sleep(0.05)
        self.fail("the CLI was not started")

    def test_answers_one_call_per_connection(self):
        self.start()
        response = self.answer(self.connect())
        self.assertEqual(1, response["protocol"])
        self.assertEqual("completed", response["status"])

    def test_answers_maintenance_requests_even_when_every_slot_is_taken(self):
        self.start(max_concurrent=1)
        slow = self.connect(model="slow")
        self.wait_for_record()
        client = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        client.connect(self.socket_path)
        client.sendall(b'{"protocol":1,"operation":"status"}\n')
        response = self.answer(client)
        self.assertEqual((1, "completed", "2.1.346"),
                         (response["protocol"], response["status"], response["cli"]["version"]))
        slow.close()

    def test_invalid_requests_start_nothing(self):
        self.start()
        response = self.answer(self.connect(model="--help"))
        self.assertEqual("rejected", response["status"])
        self.assertFalse(self.record.exists())

    def test_calls_beyond_the_limit_are_refused_as_busy(self):
        self.start(max_concurrent=1)
        slow = self.connect(model="slow")
        self.wait_for_record()
        self.assertEqual("busy", self.answer(self.connect())["status"])
        slow.close()

    def test_closing_the_connection_stops_the_cli(self):
        self.start()
        client = self.connect(model="slow")
        pid = self.wait_for_record()["pid"]
        client.close()
        self.assertProcessGone(pid)


if __name__ == "__main__":
    unittest.main()
