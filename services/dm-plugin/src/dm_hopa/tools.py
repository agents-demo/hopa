"""The three HOPA ToolProviders offered by the dm_hopa plugin.

Each provider implements a synchronous ``declaration()`` for Home's tool list,
a pure ``validate`` (arguments schema and in-memory readiness) and one physical
``execute`` attempt. ``hopa_send_task`` also implements ``approval_request``,
which always returns a prompt naming the device and the goal.
"""
from __future__ import annotations

import json
from collections.abc import Mapping
from typing import Any
import uuid

from server.plugin_gateway.loading import ImplementationRef, ToolOffer
from server.plugin_gateway.proxy import (
    AttemptOutcome,
    PluginApprovalPrompt,
    ProviderFailure,
    ProviderRejected,
    ProviderResult,
    ToolCall,
    ToolErrorCode,
)

from .link import LinkCallError, LinkLifecycle

# Matches core/backend .../link/TaskDraft.kt TaskDraft.MAX_GOAL_CHARS = 2_000.
MAX_GOAL_CHARS = 2_000

# UUID v5 namespace for hopa_send_task operation ids:
#   uuid5(uuid.NAMESPACE_URL, "dm-hopa:task-send:operation-id:v1")
# Name = canonical JSON array [sealed_operation_id, call_id]. The Host's
# sealed OperationIdentity is stable across physical retries, while attempt_id
# is minted again per retry; the call id stays the same for a retried call.
OPERATION_ID_NAMESPACE = uuid.uuid5(uuid.NAMESPACE_URL, "dm-hopa:task-send:operation-id:v1")


def operation_id_for(call: ToolCall) -> str:
    """Deterministic UUID v5 for one Host-sealed operation and call id."""
    name = json.dumps(
        [call.attempt.operation.operation_id, call.call_id],
        ensure_ascii=False,
        separators=(",", ":"),
    )
    return str(uuid.uuid5(OPERATION_ID_NAMESPACE, name))


def _json_text(value: Mapping[str, Any]) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def _is_uuid(value: object) -> bool:
    if type(value) is not str:
        return False
    try:
        parsed = uuid.UUID(value)
    except (ValueError, AttributeError, TypeError):
        return False
    return str(parsed) == value.lower()


class _HopaToolProvider:
    name: str = ""
    read_only: bool = False

    def __init__(self, link: LinkLifecycle) -> None:
        self._link = link
        self.reference = ImplementationRef("tool", self.name, "1")
        self.resource = self.name

    def validate(self, call: ToolCall, arguments: Mapping[str, Any]) -> None:
        self._validate_arguments(arguments)
        if not self._link.ready_for_call():
            raise ProviderRejected(ToolErrorCode.CONSTRAINT)

    def _request(self, payload: Mapping[str, Any]) -> dict[str, Any]:
        try:
            return self._link.request_sync(payload)
        except LinkCallError as exc:
            outcome = AttemptOutcome.UNKNOWN if exc.unknown else AttemptOutcome.FAILED
            raise ProviderFailure(outcome) from exc

    def declaration(self) -> dict[str, Any]:
        raise NotImplementedError

    def _validate_arguments(self, arguments: Mapping[str, Any]) -> None:
        raise NotImplementedError

    def execute(self, call: ToolCall, arguments: Mapping[str, Any]) -> ProviderResult:
        raise NotImplementedError


class HopaDevicesProvider(_HopaToolProvider):
    name = "hopa_devices"
    read_only = True

    def declaration(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": (
                    "List the user's HOPA devices. Returns each device's id, name, "
                    "platform, reachability, and whether it holds the HOPA key."
                ),
                "parameters": {
                    "type": "object",
                    "properties": {},
                    "additionalProperties": False,
                },
            },
        }

    def _validate_arguments(self, arguments: Mapping[str, Any]) -> None:
        if type(arguments) is not dict or arguments:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)

    def execute(self, call: ToolCall, arguments: Mapping[str, Any]) -> ProviderResult:
        self._validate_arguments(arguments)
        response = self._request({"type": "devices.list"})
        if response.get("type") != "devices":
            raise ProviderFailure(AttemptOutcome.FAILED)
        raw_devices = response.get("devices")
        if type(raw_devices) is not list:
            raise ProviderFailure(AttemptOutcome.FAILED)
        devices: list[dict[str, Any]] = []
        for item in raw_devices:
            if type(item) is not dict:
                raise ProviderFailure(AttemptOutcome.FAILED)
            devices.append({
                "deviceId": item.get("deviceId"),
                "name": item.get("name"),
                "platform": item.get("platform"),
                "reachable": item.get("reachable"),
                "hasKey": item.get("hasKey"),
            })
        content = _json_text({"devices": devices})
        return ProviderResult(call.call_id, call.attempt.attempt_id, content)


class HopaSendTaskProvider(_HopaToolProvider):
    name = "hopa_send_task"
    read_only = False

    def declaration(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": (
                    "Send a task goal to one HOPA device. DigitalMate asks the user to "
                    "approve the target device and goal before anything is sent."
                ),
                "parameters": {
                    "type": "object",
                    "properties": {
                        "toDeviceId": {
                            "type": "string",
                            "format": "uuid",
                            "description": "Target HOPA device id (UUID).",
                        },
                        "goal": {
                            "type": "string",
                            "minLength": 1,
                            "maxLength": MAX_GOAL_CHARS,
                            "description": "Task goal sent to the device.",
                        },
                    },
                    "required": ["toDeviceId", "goal"],
                    "additionalProperties": False,
                },
            },
        }

    def _validate_arguments(self, arguments: Mapping[str, Any]) -> None:
        if type(arguments) is not dict:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)
        if set(arguments) != {"toDeviceId", "goal"}:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)
        if not _is_uuid(arguments.get("toDeviceId")):
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)
        goal = arguments.get("goal")
        if type(goal) is not str or not 1 <= len(goal) <= MAX_GOAL_CHARS:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)

    def execute(self, call: ToolCall, arguments: Mapping[str, Any]) -> ProviderResult:
        self._validate_arguments(arguments)
        response = self._request({
            "type": "task.send",
            "operationId": operation_id_for(call),
            "toDeviceId": arguments["toDeviceId"],
            "goal": arguments["goal"],
        })
        if response.get("type") != "task.sent":
            raise ProviderFailure(AttemptOutcome.UNKNOWN)
        task_id = response.get("taskId")
        replayed = response.get("replayed")
        if type(task_id) is not str or not task_id or type(replayed) is not bool:
            raise ProviderFailure(AttemptOutcome.UNKNOWN)
        content = _json_text({"taskId": task_id, "replayed": replayed})
        return ProviderResult(call.call_id, call.attempt.attempt_id, content)

    def approval_request(self, *, tool: str, arguments_json: str) -> PluginApprovalPrompt:
        """Always returns a prompt; synchronous, no I/O, defensive on bad JSON."""
        parsed: dict[str, Any] | None = None
        if type(arguments_json) is str:
            try:
                candidate = json.loads(arguments_json)
            except (ValueError, TypeError):
                candidate = None
            if type(candidate) is dict:
                parsed = candidate
        device_label = "unknown device"
        goal_text = "No goal provided."
        if parsed is not None:
            raw_device = parsed.get("toDeviceId")
            if type(raw_device) is str and raw_device.strip():
                device_label = self._link.device_label(raw_device)
            raw_goal = parsed.get("goal")
            if type(raw_goal) is str and raw_goal.strip():
                goal_text = raw_goal
        return PluginApprovalPrompt(title=f"Send a task to {device_label}", text=goal_text)


class HopaTaskStatusProvider(_HopaToolProvider):
    name = "hopa_task_status"
    read_only = True

    def declaration(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": "Read the status and result summary of a HOPA task by its task id.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "taskId": {
                            "type": "string",
                            "minLength": 1,
                            "description": "Task id returned by hopa_send_task.",
                        },
                    },
                    "required": ["taskId"],
                    "additionalProperties": False,
                },
            },
        }

    def _validate_arguments(self, arguments: Mapping[str, Any]) -> None:
        if type(arguments) is not dict or set(arguments) != {"taskId"}:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)
        task_id = arguments.get("taskId")
        if type(task_id) is not str or not task_id:
            raise ProviderRejected(ToolErrorCode.BAD_INPUT)

    def execute(self, call: ToolCall, arguments: Mapping[str, Any]) -> ProviderResult:
        self._validate_arguments(arguments)
        response = self._request({"type": "task.get", "taskId": arguments["taskId"]})
        if response.get("type") != "task":
            raise ProviderFailure(AttemptOutcome.FAILED)
        task = response.get("task")
        if type(task) is not dict:
            raise ProviderFailure(AttemptOutcome.FAILED)
        content = _json_text({"task": task})
        return ProviderResult(call.call_id, call.attempt.attempt_id, content)


def tool_offers(link: LinkLifecycle) -> tuple[ToolOffer, ...]:
    providers = (
        HopaDevicesProvider(link),
        HopaSendTaskProvider(link),
        HopaTaskStatusProvider(link),
    )
    return tuple(
        ToolOffer(
            reference=provider.reference,
            provider=provider,
            identity=f"dm-hopa:{provider.name}:1".encode("ascii"),
            ready=lambda: True,
            read_only=provider.read_only,
        )
        for provider in providers
    )
