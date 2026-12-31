"""Link-host subprocess lifecycle and NDJSON client for the dm_hopa plugin.

One link host runs per Boot. ``start`` spawns it with a minimal fixed environment
and returns at once: the Host's shared 5 s background start window must not wait
for a JVM to print ``hello``. A supervisor task reads stdout events and responses
and keeps the in-memory status; unknown or malformed traffic never crashes the
plugin. No restart is attempted after the process exits.

``ToolProvider.execute`` runs on a Host worker thread, while
``BackgroundGate.enter()`` and ``BackgroundWork.release()`` are only legal on the
Boot event loop. Every request is therefore a coroutine scheduled on that loop;
the worker thread waits for its result.
"""
from __future__ import annotations

import asyncio
from collections.abc import Mapping, Sequence
import concurrent.futures
from dataclasses import dataclass
import json
import logging
import os
import signal
import threading
import time
from typing import Any

_LOG = logging.getLogger(__name__)

# The child gets only a fixed minimal PATH: the server's environment, including
# secrets and the plugin's own variables, never reaches the link host process.
_LINK_ENV = {"PATH": "/usr/local/bin:/usr/bin:/bin"}

_SHUTDOWN_WAIT_S = 1.0
_EXIT_WAIT_S = 1.0
_TERMINATE_WAIT_S = 1.0
_POLL_S = 0.01

# Link-host protocol error codes that are expected refusals. Every error except
# E_UNKNOWN is treated as a known failure with nothing sent; see tools.py.
_ERROR_UNKNOWN = "E_UNKNOWN"


class LinkCallError(Exception):
    """A request that did not produce a successful response.

    ``unknown`` is True only when the request may have been written to the link
    host and its external outcome is uncertain. Callers map that to
    ``ProviderFailure(UNKNOWN)`` so the Host reconciles; otherwise the failure is
    known and mapped to ``ProviderFailure(FAILED)``.
    """

    def __init__(self, *, unknown: bool, reason: str = "") -> None:
        super().__init__(reason or "link request failed")
        self.unknown = unknown


class _LinkClosed(Exception):
    """The link host could not be reached or its stdout reached EOF."""


class _Progress:
    """Written flag shared between the request coroutine and the waiting worker."""

    __slots__ = ("written",)

    def __init__(self) -> None:
        self.written = False


@dataclass(frozen=True, slots=True)
class LinkSnapshot:
    """In-memory status derived only from link-host events."""

    hello_seen: bool
    signed_in: bool
    key_held: bool
    connected: bool
    protocol: int | None


def _safe_diagnostic(raw: bytes) -> str:
    text = raw.decode("utf-8", errors="replace").strip()
    text = "".join(char if char.isprintable() else " " for char in text)
    return text[:300]


class LinkLifecycle:
    """BackgroundLifecycle for the ``hopa-link`` background."""

    def __init__(self, *, launcher: str, arguments: Sequence[str], call_timeout_s: float = 20.0) -> None:
        if type(launcher) is not str or not launcher.strip():
            raise ValueError("launcher must be a nonempty path")
        if type(call_timeout_s) not in (int, float) or call_timeout_s <= 0:
            raise ValueError("call_timeout_s must be positive")
        self._argv = (launcher, *(str(argument) for argument in arguments))
        self._call_timeout_s = float(call_timeout_s)
        self._boot_loop: asyncio.AbstractEventLoop | None = None
        self._gate: Any = None
        self._process: asyncio.subprocess.Process | None = None
        self._supervisor_task: asyncio.Task[None] | None = None
        self._stderr_task: asyncio.Task[None] | None = None
        self._write_lock: asyncio.Lock | None = None
        self._pending: dict[str, asyncio.Future[dict[str, Any]]] = {}
        self._idle: asyncio.Event | None = None
        self._inflight = 0
        self._request_counter = 0
        self._status_lock = threading.Lock()
        self._accepting = False
        self._closing = False
        self._hello_seen = False
        self._signed_in = False
        self._key_held = False
        self._connected = False
        self._protocol: int | None = None
        self._device_names: dict[str, str] = {}

    @property
    def call_timeout_s(self) -> float:
        return self._call_timeout_s

    # -- status read surface used by validate and approval_request (no I/O) ---

    def state(self) -> LinkSnapshot:
        with self._status_lock:
            return LinkSnapshot(
                hello_seen=self._hello_seen,
                signed_in=self._signed_in,
                key_held=self._key_held,
                connected=self._connected,
                protocol=self._protocol,
            )

    @property
    def running(self) -> bool:
        process = self._process
        return process is not None and process.returncode is None

    def gate_open(self) -> bool:
        if not self._accepting or self._closing or self._gate is None:
            return False
        process = self._process
        if process is None or process.returncode is not None:
            return False
        available = getattr(self._gate, "available", None)
        if callable(available):
            try:
                return bool(available())
            except Exception:
                return False
        return True

    def ready_for_call(self) -> bool:
        if not self.gate_open():
            return False
        snapshot = self.state()
        return snapshot.hello_seen and snapshot.signed_in and snapshot.key_held

    def device_label(self, device_id: str | None) -> str:
        if type(device_id) is not str or not device_id.strip():
            return "unknown device"
        with self._status_lock:
            name = self._device_names.get(device_id)
        return name if type(name) is str and name.strip() else device_id

    # -- BackgroundLifecycle --------------------------------------------------

    async def start(self, *, gate: Any, deadline: float) -> None:
        if self._process is not None:
            raise RuntimeError("link lifecycle is single use")
        loop = asyncio.get_running_loop()
        self._boot_loop = loop
        self._gate = gate
        self._write_lock = asyncio.Lock()
        self._idle = asyncio.Event()
        self._idle.set()
        process = await asyncio.create_subprocess_exec(
            *self._argv,
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            env=dict(_LINK_ENV),
            start_new_session=True,
        )
        self._process = process
        self._accepting = True
        self._supervisor_task = loop.create_task(self._supervise())
        self._stderr_task = loop.create_task(self._drain_stderr())
        # Return at once and never wait for hello; the Host shares one 5 s
        # start window across every background.

    def stop_accepting(self) -> None:
        self._accepting = False

    async def drain(self, *, deadline: float) -> None:
        idle = self._idle
        if idle is None:
            return
        loop = asyncio.get_running_loop()
        while not idle.is_set():
            remaining = deadline - loop.time()
            if remaining <= 0:
                return
            try:
                await asyncio.wait_for(idle.wait(), timeout=remaining)
            except TimeoutError:
                return

    async def close(self, *, deadline: float) -> None:
        self._closing = True
        self._accepting = False
        loop = asyncio.get_running_loop()
        process = self._process
        if process is not None:
            if process.returncode is None and process.stdin is not None:
                await self._send_shutdown(process, deadline)
            if process.stdin is not None:
                try:
                    process.stdin.close()
                except Exception:
                    pass
            if process.returncode is None:
                grace = min(_EXIT_WAIT_S, max(0.0, deadline - loop.time()))
                if grace > 0:
                    await self._wait_exit(process, grace)
            if process.returncode is None:
                await self._terminate(process, deadline)
            else:
                try:
                    await process.wait()
                except Exception:
                    pass
        supervisor = self._supervisor_task
        if supervisor is not None and not supervisor.done():
            remaining = max(0.0, deadline - loop.time())
            if remaining > 0:
                await asyncio.wait((supervisor,), timeout=min(remaining, 0.5))
            if not supervisor.done():
                supervisor.cancel()
                try:
                    await supervisor
                except (asyncio.CancelledError, Exception):
                    pass
        stderr_task = self._stderr_task
        if stderr_task is not None and not stderr_task.done():
            stderr_task.cancel()
            try:
                await stderr_task
            except (asyncio.CancelledError, Exception):
                pass
        self._fail_pending(_LinkClosed("link host closed"))

    # -- worker-thread request entry -----------------------------------------

    def request_sync(self, request: Mapping[str, Any]) -> dict[str, Any]:
        """Send one request from a worker thread and return its response frame.

        Raises ``LinkCallError`` with ``unknown`` set according to the outcome
        table in contracts/dm-hopa-tools.md.
        """
        loop = self._boot_loop
        if loop is None or not loop.is_running() or self._gate is None:
            raise LinkCallError(unknown=False, reason="link host not started")
        progress = _Progress()
        deadline = time.monotonic() + self._call_timeout_s
        future = asyncio.run_coroutine_threadsafe(
            self._enter_and_request(dict(request), progress, deadline), loop
        )
        try:
            response = future.result(timeout=self._call_timeout_s)
        except concurrent.futures.TimeoutError:
            future.cancel()
            raise LinkCallError(unknown=progress.written, reason="timeout") from None
        if response.get("type") == "error":
            code = response.get("code")
            raise LinkCallError(unknown=(code == _ERROR_UNKNOWN), reason=f"link host error {code}")
        if response.get("type") == "devices":
            self._cache_devices(response)
        return response

    async def _enter_and_request(
        self, request: dict[str, Any], progress: _Progress, deadline: float
    ) -> dict[str, Any]:
        gate = self._gate
        if gate is None:
            raise LinkCallError(unknown=False, reason="gate missing")
        work = gate.enter()
        if work is None:
            raise LinkCallError(unknown=False, reason="gate closed")
        self._inflight += 1
        if self._idle is not None:
            self._idle.clear()
        request_id: str | None = None
        try:
            if not self._can_send_now():
                raise LinkCallError(unknown=False, reason="link host not ready")
            request_id = self._next_request_id()
            payload = {"id": request_id, **request}
            pending: asyncio.Future[dict[str, Any]] = asyncio.get_running_loop().create_future()
            self._pending[request_id] = pending
            await self._write_line(payload, progress)
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise LinkCallError(unknown=progress.written, reason="timeout")
            try:
                response = await asyncio.wait_for(pending, timeout=remaining)
            except TimeoutError:
                raise LinkCallError(unknown=progress.written, reason="timeout") from None
            return response
        except _LinkClosed as exc:
            raise LinkCallError(unknown=progress.written, reason=str(exc) or "closed") from exc
        finally:
            if request_id is not None:
                self._pending.pop(request_id, None)
            self._inflight -= 1
            if self._inflight == 0 and self._idle is not None:
                self._idle.set()
            work.release()

    def _can_send_now(self) -> bool:
        if not self._accepting or self._closing:
            return False
        process = self._process
        if process is None or process.returncode is not None or process.stdin is None:
            return False
        with self._status_lock:
            return self._hello_seen and self._signed_in and self._key_held

    async def _write_line(self, payload: dict[str, Any], progress: _Progress) -> None:
        process = self._process
        lock = self._write_lock
        if process is None or process.stdin is None or lock is None:
            raise _LinkClosed("link host not running")
        line = json.dumps(payload, ensure_ascii=False, separators=(",", ":")) + "\n"
        async with lock:
            if process.returncode is not None:
                raise _LinkClosed("link host exited")
            try:
                process.stdin.write(line.encode("utf-8"))
            except (BrokenPipeError, ConnectionResetError, OSError) as exc:
                raise _LinkClosed("link host stdin closed") from exc
            # From here on the request may have reached the host: a later
            # failure is unknown, never a known refusal.
            progress.written = True
            try:
                await process.stdin.drain()
            except (BrokenPipeError, ConnectionResetError, OSError) as exc:
                raise _LinkClosed("link host stdin closed") from exc

    def _next_request_id(self) -> str:
        self._request_counter += 1
        return f"dm-hopa-{self._request_counter}"

    # -- supervisor and NDJSON parsing ---------------------------------------

    async def _supervise(self) -> None:
        reason: str | None = None
        try:
            await self._read_lines()
            process = self._process
            if process is not None:
                try:
                    await process.wait()
                except Exception:
                    pass
            if not self._closing:
                reason = "worker_exited"
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            _LOG.error("hopa link host supervisor failed: %s", type(exc).__name__)
            if not self._closing:
                reason = "worker_failed"
        finally:
            self._accepting = False
            with self._status_lock:
                self._connected = False
            self._fail_pending(_LinkClosed("link host stopped"))
            if reason is not None:
                self._report_gate_failure(reason)

    async def _read_lines(self) -> None:
        process = self._process
        if process is None or process.stdout is None:
            return
        while True:
            raw = await process.stdout.readline()
            if not raw:
                return
            line = raw.decode("utf-8", errors="replace").strip()
            if not line:
                continue
            try:
                message = json.loads(line)
            except ValueError:
                _LOG.warning("hopa link host sent malformed JSON")
                continue
            if type(message) is not dict:
                _LOG.warning("hopa link host sent a non-object line")
                continue
            self._handle_message(message)

    def _handle_message(self, message: dict[str, Any]) -> None:
        if "id" in message:
            message_id = message.get("id")
            if type(message_id) is str:
                pending = self._pending.get(message_id)
                if pending is not None and not pending.done():
                    pending.set_result(message)
                return
            _LOG.warning("hopa link host sent a response without a usable request id")
            return
        self._handle_event(message)

    def _handle_event(self, message: dict[str, Any]) -> None:
        event_type = message.get("type")
        if event_type == "hello":
            protocol = message.get("protocol")
            with self._status_lock:
                self._hello_seen = True
                self._protocol = protocol if type(protocol) is int else None
                self._signed_in = message.get("signedIn") is True
                self._key_held = message.get("keyHeld") is True
        elif event_type == "session":
            with self._status_lock:
                self._signed_in = message.get("signedIn") is True
                self._key_held = message.get("keyHeld") is True
        elif event_type == "key.ready":
            with self._status_lock:
                self._key_held = True
        elif event_type == "link.state":
            with self._status_lock:
                self._connected = message.get("connected") is True
        elif event_type == "task.updated":
            return
        else:
            _LOG.info("hopa link host sent an unknown event type")

    async def _drain_stderr(self) -> None:
        process = self._process
        if process is None or process.stderr is None:
            return
        try:
            while True:
                raw = await process.stderr.readline()
                if not raw:
                    return
                line = _safe_diagnostic(raw)
                if line:
                    _LOG.info("hopa link host: %s", line)
        except asyncio.CancelledError:
            raise
        except Exception:
            _LOG.debug("hopa link host stderr drain failed")

    def _cache_devices(self, response: Mapping[str, Any]) -> None:
        devices = response.get("devices")
        if type(devices) is not list:
            return
        updates: dict[str, str] = {}
        for item in devices:
            if type(item) is not dict:
                continue
            device_id = item.get("deviceId")
            name = item.get("name")
            if type(device_id) is str and device_id.strip() and type(name) is str and name.strip():
                updates[device_id] = name
        if updates:
            with self._status_lock:
                self._device_names.update(updates)

    def _fail_pending(self, error: BaseException) -> None:
        pending = list(self._pending.values())
        self._pending.clear()
        for future in pending:
            if not future.done():
                future.set_exception(error)

    def _report_gate_failure(self, reason: str) -> None:
        gate = self._gate
        if gate is None:
            return
        try:
            gate.fail(reason)
        except Exception:
            _LOG.error("hopa link host gate failure report failed")

    # -- close helpers --------------------------------------------------------

    async def _send_shutdown(self, process: asyncio.subprocess.Process, deadline: float) -> None:
        loop = asyncio.get_running_loop()
        request_id = self._next_request_id()
        future: asyncio.Future[dict[str, Any]] = loop.create_future()
        self._pending[request_id] = future
        progress = _Progress()
        try:
            try:
                await self._write_line({"type": "shutdown", "id": request_id}, progress)
            except Exception:
                return
            wait_s = min(_SHUTDOWN_WAIT_S, max(0.0, deadline - loop.time()))
            if wait_s > 0 and not future.done():
                try:
                    await asyncio.wait_for(future, timeout=wait_s)
                except TimeoutError:
                    pass
                except asyncio.CancelledError:
                    raise
                except Exception:
                    pass
        finally:
            self._pending.pop(request_id, None)
            if not future.done():
                future.cancel()

    @staticmethod
    def _signal_group(process: asyncio.subprocess.Process, sig: int) -> None:
        try:
            os.killpg(process.pid, sig)
        except ProcessLookupError:
            pass
        except OSError:
            try:
                process.send_signal(sig)
            except ProcessLookupError:
                pass

    async def _wait_exit(self, process: asyncio.subprocess.Process, timeout: float) -> bool:
        loop = asyncio.get_running_loop()
        end = loop.time() + max(0.0, timeout)
        while process.returncode is None and loop.time() < end:
            await asyncio.sleep(_POLL_S)
        return process.returncode is not None

    async def _terminate(self, process: asyncio.subprocess.Process, deadline: float) -> None:
        loop = asyncio.get_running_loop()
        if process.returncode is not None:
            return
        self._signal_group(process, signal.SIGTERM)
        term_wait = min(_TERMINATE_WAIT_S, max(0.0, deadline - loop.time()))
        if await self._wait_exit(process, term_wait):
            try:
                await process.wait()
            except Exception:
                pass
            return
        self._signal_group(process, signal.SIGKILL)
        await self._wait_exit(process, 1.0)
        try:
            await process.wait()
        except Exception:
            pass
