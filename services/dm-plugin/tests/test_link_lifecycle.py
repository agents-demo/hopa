"""Background lifecycle tests with a fake link host over pipes."""
from __future__ import annotations

import asyncio
import threading
import time
import uuid

import pytest

from server.plugin_gateway.proxy import (
    AttemptOutcome,
    ProviderFailure,
    ProviderRejected,
    ToolErrorCode,
)


def _ready_harness(hopa_harness, **behavior):
    merged = {"hello": {"signedIn": True, "keyHeld": True}}
    merged.update(behavior)
    harness = hopa_harness(merged)
    harness.start()
    harness.wait_state(hello_seen=True, signed_in=True, key_held=True)
    return harness


def test_start_returns_before_hello(hopa_harness):
    harness = hopa_harness(
        {
            "hello_delay_s": 0.9,
            "hello": {"signedIn": True, "keyHeld": True},
        }
    )
    elapsed = harness.start()
    # start() spawns and returns; it must not wait for the delayed hello.
    assert elapsed < 0.5
    assert harness.state().hello_seen is False
    harness.wait_state(hello_seen=True, signed_in=True, key_held=True)


def test_status_updates_from_hello_session_key_ready_and_link_state(hopa_harness):
    harness = hopa_harness(
        {
            "hello": {"signedIn": False, "keyHeld": False},
            "timeline": [
                {"delay": 0.05, "event": {"type": "session", "signedIn": True, "keyHeld": False}},
                {"delay": 0.20, "event": {"type": "link.state", "connected": True, "reason": "live"}},
                {"delay": 0.20, "event": {"type": "key.ready"}},
                {"delay": 0.20, "event": {"type": "link.state", "connected": False, "reason": "reconnect"}},
                {"delay": 0.05, "event": {"type": "session", "signedIn": False, "keyHeld": False}},
            ],
        }
    )
    harness.start()
    snapshot = harness.wait_state(
        hello_seen=True, signed_in=False, key_held=False, connected=False
    )
    assert snapshot.protocol == 1
    harness.wait_state(signed_in=True, key_held=False, connected=False)
    harness.wait_state(connected=True, signed_in=True, key_held=False)
    harness.wait_state(key_held=True, connected=True)
    harness.wait_state(connected=False, key_held=True)
    harness.wait_state(signed_in=False, key_held=False)


def test_hello_signed_in_and_key_held_are_read_from_hello_event(hopa_harness):
    harness = hopa_harness({"hello": {"signedIn": True, "keyHeld": False}})
    harness.start()
    harness.wait_state(hello_seen=True, signed_in=True, key_held=False, connected=False)
    assert harness.lifecycle.ready_for_call() is False


def test_process_exit_reports_worker_exited(hopa_harness):
    harness = hopa_harness({"exit_after_hello": True})
    harness.start()
    harness.wait_state(hello_seen=True)
    harness.wait_gate_failure("worker_exited")
    harness.wait(lambda: not harness.lifecycle.running)
    assert harness.state().connected is False


def test_unexpected_supervisor_error_reports_worker_failed(hopa_harness):
    def boom(message):
        raise RuntimeError("boom")

    failing = hopa_harness({"hello": {"signedIn": True, "keyHeld": True}})
    failing.lifecycle._handle_event = boom
    failing.start()
    failing.wait_gate_failure("worker_failed")


def test_validate_and_execute_gate_states(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness)
    call = make_call({}, tool="hopa_devices")
    # Gate closed: validate rejects as CONSTRAINT, execute fails known, nothing sent.
    harness.gate.open = False
    with pytest.raises(ProviderRejected) as rejected:
        harness.validate("hopa_devices", call, {})
    assert rejected.value.code is ToolErrorCode.CONSTRAINT
    with pytest.raises(ProviderFailure) as failure:
        harness.call("hopa_devices", call, {})
    assert failure.value.outcome is AttemptOutcome.FAILED
    assert harness.gate.entries == 0
    assert harness.received() == []

    # Open again, then stop_accepting: validate rejects, execute fails known,
    # leaving one entered work lease that is released.
    harness.gate.open = True

    async def _stop():
        harness.lifecycle.stop_accepting()

    harness.run(_stop())
    with pytest.raises(ProviderRejected) as rejected2:
        harness.validate("hopa_devices", call, {})
    assert rejected2.value.code is ToolErrorCode.CONSTRAINT
    with pytest.raises(ProviderFailure) as failure2:
        harness.call("hopa_devices", call, {})
    assert failure2.value.outcome is AttemptOutcome.FAILED
    assert harness.gate.entries == 1
    assert harness.gate.releases == 1
    assert harness.received() == []


def test_stop_accepting_and_drain_wait_for_inflight_request(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, delay_response_s=0.25)
    call = make_call({}, tool="hopa_devices")
    result_holder: dict = {}

    def worker():
        try:
            result_holder["result"] = harness.call("hopa_devices", call, {})
        except BaseException as exc:  # noqa: BLE001 - surfaced by assertion below
            result_holder["error"] = exc

    thread = threading.Thread(target=worker)
    thread.start()
    harness.wait(lambda: len(harness.received()) >= 1)
    assert harness.gate.entries == 1
    assert harness.gate.releases == 0

    async def _stop():
        harness.lifecycle.stop_accepting()

    harness.run(_stop())
    with pytest.raises(ProviderRejected) as rejected:
        harness.validate("hopa_devices", call, {})
    assert rejected.value.code is ToolErrorCode.CONSTRAINT

    async def _drain():
        loop = asyncio.get_running_loop()
        started = loop.time()
        await harness.lifecycle.drain(deadline=loop.time() + 2.0)
        return loop.time() - started

    elapsed = harness.run(_drain())
    thread.join(timeout=3.0)
    assert not thread.is_alive()
    assert "error" not in result_holder, result_holder
    assert elapsed >= 0.05
    assert harness.gate.releases == 1
    assert harness.gate.entries == 1


def test_close_sends_shutdown_and_waits_for_bye_then_terminates(hopa_harness):
    harness = _ready_harness(hopa_harness)
    harness.close(timeout=2.0)
    requests = harness.received()
    shutdowns = [item for item in requests if item.get("type") == "shutdown"]
    assert len(shutdowns) == 1
    assert isinstance(shutdowns[0].get("id"), str)
    assert harness.bye_sent() is True
    assert harness.lifecycle.running is False
    # Intentional shutdown does not report a worker failure.
    assert harness.gate.failures == []
    # Closing twice is harmless.
    harness.close(timeout=0.1)


def test_close_terminates_process_when_shutdown_is_ignored(hopa_harness):
    harness = _ready_harness(hopa_harness, ignore_shutdown=True)
    started = time.monotonic()
    harness.close(timeout=0.3)
    elapsed = time.monotonic() - started
    assert elapsed < 2.0
    assert harness.bye_sent() is False
    assert harness.lifecycle.running is False
    assert any(item.get("type") == "shutdown" for item in harness.received())
