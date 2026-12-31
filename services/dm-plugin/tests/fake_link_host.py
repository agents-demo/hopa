"""Fake link host used by the dm_hopa tests over stdio pipes; no network."""
from __future__ import annotations

import json
import os
import sys
import time

sys.stdin.reconfigure(encoding="utf-8")
sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")


def _arg(name: str) -> str | None:
    args = sys.argv[1:]
    for index, value in enumerate(args):
        if value == name and index + 1 < len(args):
            return args[index + 1]
        if value.startswith(name + "="):
            return value.split("=", 1)[1]
    return None


data_dir = _arg("--data-dir") or "."
os.makedirs(data_dir, exist_ok=True)
behavior: dict = {}
behavior_path = os.path.join(data_dir, "behavior.json")
if os.path.exists(behavior_path):
    with open(behavior_path, encoding="utf-8") as handle:
        behavior = json.load(handle)

received_path = os.path.join(data_dir, "received.jsonl")
bye_marker = os.path.join(data_dir, "bye_sent")
received = open(received_path, "a", encoding="utf-8", buffering=1)

sys.stderr.write("hopa-link-host: fake started\n")
sys.stderr.flush()


def emit(message: dict) -> None:
    sys.stdout.write(json.dumps(message, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def log_request(message: dict) -> None:
    received.write(json.dumps(message, ensure_ascii=False) + "\n")
    received.flush()


delay = behavior.get("hello_delay_s", 0)
if isinstance(delay, (int, float)) and delay > 0:
    time.sleep(delay)

hello = {"type": "hello", "protocol": 1, "signedIn": False, "keyHeld": False}
if isinstance(behavior.get("hello"), dict):
    hello.update(behavior["hello"])
emit(hello)

if behavior.get("exit_after_hello"):
    exit_delay = behavior.get("exit_after_hello_s", 0)
    if isinstance(exit_delay, (int, float)) and exit_delay > 0:
        time.sleep(exit_delay)
    sys.exit(0)

for item in behavior.get("timeline", []) or []:
    if not isinstance(item, dict):
        continue
    item_delay = item.get("delay", 0)
    if isinstance(item_delay, (int, float)) and item_delay > 0:
        time.sleep(item_delay)
    event = item.get("event")
    if isinstance(event, dict):
        emit(event)

tasks_by_operation: dict[str, str] = {}

for line in sys.stdin:
    text = line.strip()
    if not text:
        continue
    try:
        request = json.loads(text)
    except ValueError:
        continue
    if not isinstance(request, dict):
        continue
    log_request(request)
    request_type = request.get("type")
    request_id = request.get("id")

    exit_on = behavior.get("exit_on_request")
    if isinstance(exit_on, str) and (exit_on == "any" or exit_on == request_type):
        os._exit(1)
    if isinstance(exit_on, list) and request_type in exit_on:
        os._exit(1)

    if request_type == "shutdown":
        if behavior.get("ignore_shutdown"):
            time.sleep(30)
            continue
        emit({"type": "bye", "id": request_id})
        with open(bye_marker, "w", encoding="utf-8") as marker:
            marker.write("bye\n")
        sys.exit(0)

    delay_by_type = behavior.get("delay_by_type")
    response_delay = behavior.get("delay_response_s", 0)
    if isinstance(delay_by_type, dict) and request_type in delay_by_type:
        response_delay = delay_by_type[request_type]
    if isinstance(response_delay, (int, float)) and response_delay > 0:
        time.sleep(response_delay)

    error_by_type = behavior.get("error_by_type") or {}
    if isinstance(error_by_type, dict) and request_type in error_by_type:
        emit({"type": "error", "id": request_id, "code": error_by_type[request_type]})
        continue

    if request_type == "devices.list":
        devices = behavior.get("devices", [])
        emit({"type": "devices", "id": request_id, "devices": devices})
    elif request_type == "task.send":
        operation_id = request.get("operationId")
        if behavior.get("idempotent"):
            if operation_id in tasks_by_operation:
                task_id = tasks_by_operation[operation_id]
                replayed = True
            else:
                task_id = f"task-{len(tasks_by_operation) + 1}"
                tasks_by_operation[operation_id] = task_id
                replayed = False
            emit({"type": "task.sent", "id": request_id, "taskId": task_id, "replayed": replayed})
        else:
            emit({
                "type": "task.sent",
                "id": request_id,
                "taskId": behavior.get("task_id", "task-1"),
                "replayed": bool(behavior.get("replayed", False)),
            })
    elif request_type == "task.get":
        task = behavior.get("task")
        if not isinstance(task, dict):
            task = {
                "taskId": request.get("taskId", "task-1"),
                "operationId": "operation-1",
                "toDeviceId": "00000000-0000-0000-0000-000000000000",
                "state": "done",
                "summary": "finished",
                "updatedAt": 123,
            }
        emit({"type": "task", "id": request_id, "task": task})
    elif request_type == "status":
        emit({
            "type": "status",
            "id": request_id,
            "signedIn": hello.get("signedIn") is True,
            "keyHeld": hello.get("keyHeld") is True,
            "connected": behavior.get("connected", False),
        })
    else:
        emit({"type": "error", "id": request_id, "code": "E_SCHEMA"})
