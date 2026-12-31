"""Fixtures for the dm_hopa plugin tests.

The fake link host is a real executable script spawned over stdio pipes; the
Boot event loop runs in a background thread so provider execute() calls block
on the test thread like the Host's worker thread.
"""
from __future__ import annotations

import asyncio
import json
import os
from pathlib import Path
import sys
import threading
import time
import uuid

import pytest

from dm_hopa.plugin import build
from server.agent_service.accounting_contracts import (
    OperationIdentity,
    OperationKind,
    PhysicalAttemptIdentity,
    ProviderBinding,
    AttemptPurpose,
)
from server.agent_service.contracts import (
    AdmittedRunIdentity,
    AuthorityIdentity,
    SessionIdentity,
    SubmissionKey,
)
from server.agent_service.session_store.proxy import BindingSnapshot
from server.plugin_gateway.loading import PluginSettings
from server.plugin_gateway.proxy import ToolCall

FAKE_LINK_HOST = Path(__file__).with_name("fake_link_host.py")


class FakeWork:
    def __init__(self, gate: "FakeGate") -> None:
        self._gate = gate
        self._released = False

    def release(self) -> None:
        if asyncio.get_running_loop() is not self._gate.loop:
            raise AssertionError("work.release must run on the Boot event loop")
        if self._released:
            raise AssertionError("background work released twice")
        self._released = True
        self._gate.releases += 1


class FakeGate:
    def __init__(self, loop: asyncio.AbstractEventLoop) -> None:
        self.loop = loop
        self.open = True
        self.entries = 0
        self.releases = 0
        self.failures: list[str] = []

    def available(self) -> bool:
        return self.open

    async def wait_open(self) -> bool:
        return self.open

    def enter(self) -> FakeWork | None:
        if asyncio.get_running_loop() is not self.loop:
            raise AssertionError("gate.enter must run on the Boot event loop")
        if not self.open:
            return None
        self.entries += 1
        return FakeWork(self)

    def fail(self, reason: str) -> None:
        if asyncio.get_running_loop() is not self.loop:
            raise AssertionError("gate.fail must run on the Boot event loop")
        self.failures.append(reason)


class HopaHarness:
    def __init__(
        self,
        tmp_path: Path,
        launcher: Path,
        behavior: dict,
        *,
        call_timeout_s: float = 1.0,
        table_extra: dict | None = None,
    ) -> None:
        self.root = tmp_path
        self.data_dir = tmp_path / "data"
        self.data_dir.mkdir(parents=True, exist_ok=True)
        (self.data_dir / "behavior.json").write_text(
            json.dumps(behavior, ensure_ascii=False), encoding="utf-8"
        )
        table: dict[str, object] = {
            "backend_url": "http://127.0.0.1:8081",
            "data_dir": str(self.data_dir),
            "issuer_url": "http://127.0.0.1:18094",
            "call_timeout_s": call_timeout_s,
        }
        if table_extra:
            table.update(table_extra)
        settings = PluginSettings(
            environment={"DIGITALMATE_HOPA_LINK": str(launcher)},
            table=table,
        )
        self.contribution = build(ports={}, settings=settings)
        self.lifecycle = self.contribution.backgrounds[0].lifecycle
        self.offers = {offer.reference.name: offer for offer in self.contribution.tools}
        self.providers = {
            offer.reference.name: offer.provider for offer in self.contribution.tools
        }
        self.loop = asyncio.new_event_loop()
        self.thread = threading.Thread(target=self.loop.run_forever, name="hopa-boot-loop", daemon=True)
        self.thread.start()
        self.gate: FakeGate | None = None
        self.started = False
        self.closed = False

    def run(self, coroutine, timeout: float = 5.0):
        return asyncio.run_coroutine_threadsafe(coroutine, self.loop).result(timeout)

    def start(self) -> float:
        gate = FakeGate(self.loop)
        self.gate = gate
        started_at = time.monotonic()
        self.run(self.lifecycle.start(gate=gate, deadline=time.monotonic() + 5.0), timeout=5.0)
        self.started = True
        return time.monotonic() - started_at

    def state(self):
        return self.lifecycle.state()

    def wait(self, predicate, timeout: float = 3.0, interval: float = 0.01):
        deadline = time.monotonic() + timeout
        last = None
        while time.monotonic() < deadline:
            last = self.state()
            if predicate():
                return True
            time.sleep(interval)
        raise AssertionError(f"condition not met within {timeout}s; last state={last!r}")

    def wait_state(self, **expected):
        def matches() -> bool:
            snapshot = self.state()
            return all(getattr(snapshot, key) == value for key, value in expected.items())

        self.wait(matches)
        return self.state()

    def wait_gate_failure(self, reason: str, timeout: float = 3.0) -> None:
        assert self.gate is not None
        self.wait(lambda: reason in self.gate.failures, timeout=timeout)

    def call(self, provider_name: str, call: ToolCall, arguments: dict):
        return self.providers[provider_name].execute(call, arguments)

    def validate(self, provider_name: str, call: ToolCall, arguments) -> None:
        self.providers[provider_name].validate(call, arguments)

    def received(self) -> list[dict]:
        path = self.data_dir / "received.jsonl"
        if not path.exists():
            return []
        result = []
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line:
                result.append(json.loads(line))
        return result

    def bye_sent(self) -> bool:
        return (self.data_dir / "bye_sent").exists()

    def close(self, timeout: float = 1.0) -> None:
        if self.closed:
            return

        async def _close():
            loop = asyncio.get_running_loop()
            await self.lifecycle.close(deadline=loop.time() + timeout)

        try:
            self.run(_close(), timeout=timeout + 4.0)
        finally:
            self.closed = True

    def shutdown_loop(self) -> None:
        if self.loop.is_running():
            self.loop.call_soon_threadsafe(self.loop.stop)
        self.thread.join(timeout=2.0)
        if not self.loop.is_closed():
            self.loop.close()


@pytest.fixture
def launcher(tmp_path: Path) -> Path:
    script = tmp_path / "hopa-link-host"
    script.write_text(
        f'#!/bin/sh\nexec "{sys.executable}" "{FAKE_LINK_HOST}" "$@"\n',
        encoding="utf-8",
        newline="\n",
    )
    script.chmod(0o755)
    return script


@pytest.fixture
def hopa_harness(tmp_path: Path, launcher: Path):
    created: list[HopaHarness] = []
    counter = {"n": 0}

    def make(behavior: dict, **kwargs) -> HopaHarness:
        counter["n"] += 1
        harness = HopaHarness(
            tmp_path / f"case-{counter['n']}",
            launcher,
            behavior,
            **kwargs,
        )
        created.append(harness)
        return harness

    yield make

    for harness in created:
        try:
            if harness.started and not harness.closed:
                harness.close(timeout=0.5)
        except Exception:
            pass
        finally:
            harness.shutdown_loop()


@pytest.fixture
def make_call():
    authority = AuthorityIdentity("workspace-test", "principal-test")
    submission = SubmissionKey(authority, "submission-test")
    session = SessionIdentity(authority, "session-test")
    admitted = AdmittedRunIdentity(submission, session, "run-test")
    snapshot = BindingSnapshot("dm-test-binding", 1, b"dm-test-binding-payload")

    def build_call(
        arguments: dict | None = None,
        *,
        call_id: str = "call-1",
        operation_id: str = "operation-1",
        attempt_id: str = "attempt-1",
        arguments_json: str | None = None,
        tool: str = "hopa_send_task",
    ) -> ToolCall:
        if arguments_json is None:
            arguments_json = json.dumps(arguments if arguments is not None else {})
        binding = ProviderBinding(tool, "1", tool, snapshot)
        operation = OperationIdentity(
            key=submission,
            operation_id=operation_id,
            kind=OperationKind.TOOL,
            provider=binding,
            prepared_action_ref="sha256:" + "0" * 64,
            admitted=admitted,
            selection_version="selection-test",
        )
        attempt = PhysicalAttemptIdentity(operation, attempt_id, AttemptPurpose.TOOL)
        return ToolCall(attempt, call_id, arguments_json)

    return build_call


DEVICE_ID = str(uuid.UUID("11111111-1111-4111-8111-111111111111"))
DEVICE_ID_2 = str(uuid.UUID("22222222-2222-4222-8222-222222222222"))
