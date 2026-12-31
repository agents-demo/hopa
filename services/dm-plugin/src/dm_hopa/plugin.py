"""DigitalMate plugin contributor for HOPA (`digitalmate.plugins` entry point)."""
from __future__ import annotations

import math
import os
from collections.abc import Mapping
from urllib.parse import urlsplit

from server.plugin_gateway.loading import (
    BackgroundOffer,
    BackgroundRef,
    Contribution,
    Contributor,
    PluginSettings,
)

from .link import LinkLifecycle
from .tools import tool_offers

ENV_LINK = "DIGITALMATE_HOPA_LINK"
DEFAULT_CALL_TIMEOUT_S = 20.0


def contributor() -> Contributor:
    """The `hopa` contributor advertised by the `digitalmate.plugins` entry point."""
    return Contributor(
        name="hopa",
        requires=frozenset(),
        optional=frozenset(),
        provides=frozenset(),
        environment=frozenset({ENV_LINK}),
        build=build,
    )


def _require_text(table: Mapping[str, object], key: str) -> str:
    value = table.get(key)
    if type(value) is not str or not value.strip():
        raise ValueError(f"plugins.hopa.{key} must be a nonempty string")
    return value.strip()


def _is_http_url(text: str) -> bool:
    try:
        parts = urlsplit(text)
        host = parts.hostname
    except ValueError:
        return False
    return parts.scheme in ("http", "https") and bool(host)


def build(*, ports: Mapping[str, object], settings: PluginSettings) -> Contribution:
    """Validate settings and return the three tools plus the hopa-link background."""
    environment = settings.environment
    launcher = environment.get(ENV_LINK)
    if type(launcher) is not str or not launcher.strip():
        raise ValueError("DIGITALMATE_HOPA_LINK is required")
    launcher = launcher.strip()
    if not os.path.isabs(launcher):
        raise ValueError("DIGITALMATE_HOPA_LINK must be an absolute path")
    table = settings.table
    if not isinstance(table, Mapping):
        raise ValueError("plugins.hopa settings must be a table")
    backend_url = _require_text(table, "backend_url")
    if not _is_http_url(backend_url):
        raise ValueError("plugins.hopa.backend_url must be an http(s) URL with a host")
    data_dir = _require_text(table, "data_dir")
    if not os.path.isabs(data_dir):
        raise ValueError("plugins.hopa.data_dir must be an absolute path")
    has_issuer = "issuer_url" in table
    has_assertion = "assertion_file" in table
    if has_issuer == has_assertion:
        raise ValueError("plugins.hopa needs exactly one of issuer_url or assertion_file")
    issuer_url: str | None = None
    assertion_file: str | None = None
    if has_issuer:
        issuer_url = _require_text(table, "issuer_url")
        if not _is_http_url(issuer_url):
            raise ValueError("plugins.hopa.issuer_url must be an http(s) URL with a host")
    else:
        assertion_file = _require_text(table, "assertion_file")
    timeout_raw = table.get("call_timeout_s", DEFAULT_CALL_TIMEOUT_S)
    if (
        type(timeout_raw) is bool
        or type(timeout_raw) not in (int, float)
        or not math.isfinite(timeout_raw)
        or timeout_raw <= 0
    ):
        raise ValueError("plugins.hopa.call_timeout_s must be a positive finite number")
    call_timeout_s = float(timeout_raw)
    arguments = ("--data-dir", data_dir, "--backend", backend_url)
    if issuer_url is not None:
        arguments = (*arguments, "--issuer-url", issuer_url)
    else:
        arguments = (*arguments, "--assertion-file", assertion_file or "")
    lifecycle = LinkLifecycle(
        launcher=launcher,
        arguments=arguments,
        call_timeout_s=call_timeout_s,
    )
    return Contribution(
        tools=tool_offers(lifecycle),
        backgrounds=(
            BackgroundOffer(
                ref=BackgroundRef(name="hopa-link", version="1"),
                lifecycle=lifecycle,
            ),
        ),
    )
