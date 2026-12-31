"""Tool declarations, validate, execute outcomes, operationId and approval_request."""
from __future__ import annotations

import json
import time
import uuid

import pytest

from dm_hopa.tools import MAX_GOAL_CHARS, OPERATION_ID_NAMESPACE, operation_id_for
from server.plugin_gateway.proxy import (
    AttemptOutcome,
    PluginApprovalPrompt,
    ProviderFailure,
    ProviderRejected,
    ProviderResult,
    ToolErrorCode,
)

DEVICE_ID = str(uuid.UUID("11111111-1111-4111-8111-111111111111"))
DEVICE_ID_2 = str(uuid.UUID("22222222-2222-4222-8222-222222222222"))
READY = {"hello": {"signedIn": True, "keyHeld": True}}


def _ready_harness(hopa_harness, behavior: dict | None = None, **kwargs):
    merged = dict(READY)
    if behavior:
        merged.update(behavior)
    harness = hopa_harness(merged, **kwargs)
    harness.start()
    harness.wait_state(hello_seen=True, signed_in=True, key_held=True)
    return harness


def _devices_behavior() -> dict:
    return {
        "devices": [
            {
                "deviceId": DEVICE_ID,
                "name": "My Phone",
                "platform": "android",
                "reachable": True,
                "hasKey": True,
            }
        ],
    }


# -- declarations and read_only -------------------------------------------------


def test_declarations_match_contract_and_read_only_flags(hopa_harness):
    harness = hopa_harness({})
    offers = harness.offers
    assert offers["hopa_devices"].read_only is True
    assert offers["hopa_send_task"].read_only is False
    assert offers["hopa_task_status"].read_only is True
    # ready() is constant true even though the background has not started.
    for offer in offers.values():
        assert offer.ready() is True
    assert harness.started is False

    devices = harness.providers["hopa_devices"].declaration()
    assert devices["type"] == "function"
    assert devices["function"]["name"] == "hopa_devices"
    assert devices["function"]["description"].strip()
    params = devices["function"]["parameters"]
    assert params["type"] == "object"
    assert params["properties"] == {}
    assert params["additionalProperties"] is False

    send = harness.providers["hopa_send_task"].declaration()
    assert send["function"]["name"] == "hopa_send_task"
    assert send["function"]["description"].strip()
    params = send["function"]["parameters"]
    assert params["type"] == "object"
    assert params["required"] == ["toDeviceId", "goal"]
    assert params["additionalProperties"] is False
    assert params["properties"]["toDeviceId"]["type"] == "string"
    assert params["properties"]["toDeviceId"]["format"] == "uuid"
    assert params["properties"]["goal"]["type"] == "string"
    assert params["properties"]["goal"]["minLength"] == 1
    assert params["properties"]["goal"]["maxLength"] == MAX_GOAL_CHARS == 2000

    status = harness.providers["hopa_task_status"].declaration()
    assert status["function"]["name"] == "hopa_task_status"
    assert status["function"]["description"].strip()
    params = status["function"]["parameters"]
    assert params["type"] == "object"
    assert params["required"] == ["taskId"]
    assert params["additionalProperties"] is False
    assert params["properties"]["taskId"]["type"] == "string"


# -- validate -------------------------------------------------------------------


@pytest.mark.parametrize(
    ("tool", "arguments"),
    [
        ("hopa_devices", {"extra": 1}),
        ("hopa_devices", {"toDeviceId": DEVICE_ID}),
        ("hopa_send_task", {"toDeviceId": DEVICE_ID}),
        ("hopa_send_task", {"goal": "x"}),
        ("hopa_send_task", {"toDeviceId": "not-a-uuid", "goal": "x"}),
        ("hopa_send_task", {"toDeviceId": 7, "goal": "x"}),
        ("hopa_send_task", {"toDeviceId": DEVICE_ID, "goal": ""}),
        ("hopa_send_task", {"toDeviceId": DEVICE_ID, "goal": "x" * (MAX_GOAL_CHARS + 1)}),
        ("hopa_send_task", {"toDeviceId": DEVICE_ID, "goal": 5}),
        ("hopa_send_task", {"toDeviceId": DEVICE_ID, "goal": "x", "other": True}),
        ("hopa_task_status", {}),
        ("hopa_task_status", {"taskId": 1}),
        ("hopa_task_status", {"taskId": ""}),
        ("hopa_task_status", {"taskId": "task-1", "other": 1}),
    ],
)
def test_validate_rejects_bad_arguments_with_bad_input(hopa_harness, make_call, tool, arguments):
    harness = _ready_harness(hopa_harness)
    call = make_call(arguments, tool=tool)
    with pytest.raises(ProviderRejected) as rejected:
        harness.validate(tool, call, arguments)
    assert rejected.value.code is ToolErrorCode.BAD_INPUT


def test_validate_accepts_boundary_goal_and_does_no_io(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness)
    for goal in ("x", "x" * MAX_GOAL_CHARS):
        args = {"toDeviceId": DEVICE_ID, "goal": goal}
        harness.validate("hopa_send_task", make_call(args), args)
    harness.validate("hopa_devices", make_call({}, tool="hopa_devices"), {})
    harness.validate(
        "hopa_task_status",
        make_call({"taskId": "task-1"}, tool="hopa_task_status"),
        {"taskId": "task-1"},
    )
    assert harness.received() == []


def test_validate_requires_hello_signed_in_key_held_and_open_gate(hopa_harness, make_call):
    harness = hopa_harness(
        {
            "hello": {"signedIn": False, "keyHeld": False},
            "timeline": [
                {"delay": 0.05, "event": {"type": "session", "signedIn": True, "keyHeld": False}},
                {"delay": 0.20, "event": {"type": "key.ready"}},
            ],
        }
    )
    call = make_call({}, tool="hopa_devices")

    # Before the background starts: gate not open, no hello -> CONSTRAINT.
    with pytest.raises(ProviderRejected) as before_start:
        harness.validate("hopa_devices", call, {})
    assert before_start.value.code is ToolErrorCode.CONSTRAINT

    harness.start()
    # Before hello -> CONSTRAINT.
    with pytest.raises(ProviderRejected) as before_hello:
        harness.validate("hopa_devices", call, {})
    assert before_hello.value.code is ToolErrorCode.CONSTRAINT

    harness.wait_state(hello_seen=True, signed_in=False, key_held=False)
    with pytest.raises(ProviderRejected) as not_signed_in:
        harness.validate("hopa_devices", call, {})
    assert not_signed_in.value.code is ToolErrorCode.CONSTRAINT

    harness.wait_state(signed_in=True, key_held=False)
    with pytest.raises(ProviderRejected) as key_not_held:
        harness.validate("hopa_devices", call, {})
    assert key_not_held.value.code is ToolErrorCode.CONSTRAINT

    harness.wait_state(key_held=True)
    assert harness.validate("hopa_devices", call, {}) is None
    assert harness.received() == []

    harness.gate.open = False
    with pytest.raises(ProviderRejected) as gate_closed:
        harness.validate("hopa_devices", call, {})
    assert gate_closed.value.code is ToolErrorCode.CONSTRAINT


def test_bad_arguments_are_checked_before_readiness(hopa_harness, make_call):
    harness = hopa_harness({})
    bad = {"toDeviceId": "bad", "goal": "x"}
    with pytest.raises(ProviderRejected) as rejected:
        harness.validate("hopa_send_task", make_call(bad), bad)
    assert rejected.value.code is ToolErrorCode.BAD_INPUT


# -- success paths --------------------------------------------------------------


def test_devices_success_and_read_only_tools_have_no_approval_request(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, _devices_behavior())
    call = make_call({}, tool="hopa_devices")
    result = harness.call("hopa_devices", call, {})
    assert isinstance(result, ProviderResult)
    assert result.call_id == call.call_id
    assert result.attempt_id == call.attempt.attempt_id
    assert json.loads(result.content) == {"devices": _devices_behavior()["devices"]}
    requests = harness.received()
    assert len(requests) == 1
    assert requests[0]["type"] == "devices.list"
    assert isinstance(requests[0]["id"], str)
    assert not hasattr(harness.providers["hopa_devices"], "approval_request")
    assert not hasattr(harness.providers["hopa_task_status"], "approval_request")


def test_send_task_success_idempotency_and_deterministic_operation_id(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, {"idempotent": True})
    args = {"toDeviceId": DEVICE_ID, "goal": "Open Settings"}
    first_call = make_call(args, call_id="call-1", operation_id="operation-1", attempt_id="attempt-1")
    first = harness.call("hopa_send_task", first_call, args)
    assert json.loads(first.content) == {"taskId": "task-1", "replayed": False}

    retry_call = make_call(args, call_id="call-1", operation_id="operation-1", attempt_id="attempt-2")
    second = harness.call("hopa_send_task", retry_call, args)
    assert json.loads(second.content) == {"taskId": "task-1", "replayed": True}

    requests = [item for item in harness.received() if item.get("type") == "task.send"]
    assert len(requests) == 2
    assert requests[0]["operationId"] == requests[1]["operationId"]
    assert requests[0]["operationId"] == operation_id_for(first_call)
    assert requests[0]["toDeviceId"] == DEVICE_ID
    assert requests[0]["goal"] == "Open Settings"
    parsed = uuid.UUID(requests[0]["operationId"])
    assert parsed.version == 5
    assert str(parsed) == requests[0]["operationId"]

    other_call = make_call(args, call_id="call-2", operation_id="operation-1", attempt_id="attempt-1")
    third = harness.call("hopa_send_task", other_call, args)
    assert json.loads(third.content) == {"taskId": "task-2", "replayed": False}
    third_request = [item for item in harness.received() if item.get("type") == "task.send"][-1]
    assert third_request["operationId"] != requests[0]["operationId"]


def test_operation_id_is_uuid5_over_operation_and_call_id_not_attempt_id(make_call):
    args = {"toDeviceId": DEVICE_ID, "goal": "Go"}
    call1 = make_call(args, call_id="call-1", operation_id="operation-1", attempt_id="attempt-a")
    call2 = make_call(args, call_id="call-1", operation_id="operation-1", attempt_id="attempt-b")
    call3 = make_call(args, call_id="call-2", operation_id="operation-1", attempt_id="attempt-a")
    call4 = make_call(args, call_id="call-1", operation_id="operation-2", attempt_id="attempt-a")
    assert operation_id_for(call1) == operation_id_for(call2)
    assert operation_id_for(call1) != operation_id_for(call3)
    assert operation_id_for(call1) != operation_id_for(call4)
    expected = str(uuid.uuid5(
        OPERATION_ID_NAMESPACE,
        json.dumps(["operation-1", "call-1"], ensure_ascii=False, separators=(",", ":")),
    ))
    assert operation_id_for(call1) == expected
    assert uuid.UUID(expected).version == 5


def test_task_status_success(hopa_harness, make_call):
    task = {
        "taskId": "task-9",
        "operationId": "operation-1",
        "toDeviceId": DEVICE_ID,
        "state": "done",
        "summary": "Settings opened",
        "updatedAt": 456,
    }
    harness = _ready_harness(hopa_harness, {"task": task})
    call = make_call({"taskId": "task-9"}, tool="hopa_task_status")
    result = harness.call("hopa_task_status", call, {"taskId": "task-9"})
    assert json.loads(result.content) == {"task": task}
    requests = harness.received()
    assert len(requests) == 1
    assert requests[0]["type"] == "task.get"
    assert requests[0]["taskId"] == "task-9"


# -- outcome table --------------------------------------------------------------


@pytest.mark.parametrize(
    "code",
    ["E_SCHEMA", "E_DEVICE", "E_NOT_FOUND", "E_KEY_WAITING", "E_LINK_DOWN", "E_AUTH", "E_OTHER"],
)
def test_known_error_codes_map_to_failed(hopa_harness, make_call, code):
    harness = _ready_harness(hopa_harness, {"error_by_type": {"devices.list": code}})
    call = make_call({}, tool="hopa_devices")
    with pytest.raises(ProviderFailure) as failure:
        harness.call("hopa_devices", call, {})
    assert failure.value.outcome is AttemptOutcome.FAILED
    assert len(harness.received()) == 1
    assert harness.gate.releases == harness.gate.entries == 1


def test_unknown_error_code_maps_to_unknown(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, {"error_by_type": {"task.send": "E_UNKNOWN"}})
    args = {"toDeviceId": DEVICE_ID, "goal": "Open"}
    call = make_call(args)
    with pytest.raises(ProviderFailure) as failure:
        harness.call("hopa_send_task", call, args)
    assert failure.value.outcome is AttemptOutcome.UNKNOWN
    assert len(harness.received()) == 1
    assert harness.gate.releases == harness.gate.entries == 1


def test_timeout_after_write_maps_to_unknown(hopa_harness, make_call):
    harness = _ready_harness(
        hopa_harness, {"delay_response_s": 0.6}, call_timeout_s=0.15
    )
    call = make_call({}, tool="hopa_devices")
    started = time.monotonic()
    with pytest.raises(ProviderFailure) as failure:
        harness.call("hopa_devices", call, {})
    elapsed = time.monotonic() - started
    assert failure.value.outcome is AttemptOutcome.UNKNOWN
    assert elapsed < 0.5
    assert len(harness.received()) == 1
    harness.wait(lambda: harness.gate.releases == harness.gate.entries == 1)
    harness.close(timeout=0.3)


def test_process_exit_after_write_maps_to_unknown_and_reports_worker_exited(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, {"exit_on_request": "task.send"})
    args = {"toDeviceId": DEVICE_ID, "goal": "Open"}
    call = make_call(args)
    with pytest.raises(ProviderFailure) as failure:
        harness.call("hopa_send_task", call, args)
    assert failure.value.outcome is AttemptOutcome.UNKNOWN
    assert any(item.get("type") == "task.send" for item in harness.received())
    harness.wait_gate_failure("worker_exited")
    harness.wait(lambda: harness.gate.releases == harness.gate.entries == 1)
    harness.wait(lambda: not harness.lifecycle.running)
    with pytest.raises(ProviderRejected) as rejected:
        harness.validate("hopa_send_task", call, args)
    assert rejected.value.code is ToolErrorCode.CONSTRAINT


# -- approval_request -----------------------------------------------------------


def test_approval_request_uses_cached_device_name_and_goal(hopa_harness, make_call):
    harness = _ready_harness(hopa_harness, _devices_behavior())
    harness.call("hopa_devices", make_call({}, tool="hopa_devices"), {})
    provider = harness.providers["hopa_send_task"]
    args_json = json.dumps({"toDeviceId": DEVICE_ID, "goal": "Open Settings and show Wi-Fi"})
    prompt = provider.approval_request(tool="hopa_send_task", arguments_json=args_json)
    assert isinstance(prompt, PluginApprovalPrompt)
    assert prompt.title == "Send a task to My Phone"
    assert prompt.text == "Open Settings and show Wi-Fi"
    # No I/O was performed by the hook.
    assert len(harness.received()) == 1


def test_approval_request_unknown_device_uses_id_and_malformed_is_safe(hopa_harness):
    harness = hopa_harness({})
    provider = harness.providers["hopa_send_task"]

    known_device_unknown = json.dumps({"toDeviceId": DEVICE_ID_2, "goal": "Do a thing"})
    prompt = provider.approval_request(tool="hopa_send_task", arguments_json=known_device_unknown)
    assert prompt.title == f"Send a task to {DEVICE_ID_2}"
    assert prompt.text == "Do a thing"

    malformed = [
        "",
        "{not-json",
        "[]",
        json.dumps({"toDeviceId": DEVICE_ID, "goal": 5}),
        json.dumps({"toDeviceId": 7, "goal": "Reach the device"}),
        json.dumps({"toDeviceId": "   ", "goal": "   "}),
        json.dumps({"goal": "No device"}),
        None,
    ]
    for arguments_json in malformed:
        prompt = provider.approval_request(tool="hopa_send_task", arguments_json=arguments_json)
        assert isinstance(prompt, PluginApprovalPrompt)
        assert prompt.title.startswith("Send a task to ")
        assert prompt.title.strip() == prompt.title
        assert prompt.text.strip()
    prompt = provider.approval_request(
        tool="hopa_send_task",
        arguments_json=json.dumps({"toDeviceId": 7, "goal": "Reach the device"}),
    )
    assert prompt.title == "Send a task to unknown device"
    assert prompt.text == "Reach the device"
    prompt = provider.approval_request(
        tool="hopa_send_task",
        arguments_json=json.dumps({"toDeviceId": DEVICE_ID, "goal": "No cache"}),
    )
    assert prompt.title == f"Send a task to {DEVICE_ID}"
    assert prompt.text == "No cache"
    assert harness.received() == []
