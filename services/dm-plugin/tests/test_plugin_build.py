"""Build, contributor and packaging-shape tests for dm_hopa."""
from __future__ import annotations

import json
import math

import pytest

from dm_hopa.plugin import ENV_LINK, build, contributor
from server.plugin_gateway.loading import (
    BackgroundOffer,
    Contribution,
    Contributor,
    ImplementationRef,
    PluginSettings,
    UnavailableReason,
    freeze_declaration,
    load_contributors,
)


def _settings(launcher: str, data_dir: str, table: dict | None = None, env: dict | None = None):
    default_table = {
        "backend_url": "http://127.0.0.1:8081",
        "data_dir": data_dir,
        "issuer_url": "http://127.0.0.1:18094",
    }
    if table is not None:
        default_table = table
    environment = {ENV_LINK: launcher} if env is None else env
    return PluginSettings(environment=environment, table=default_table)


def test_contributor_fields():
    value = contributor()
    assert isinstance(value, Contributor)
    assert value.name == "hopa"
    assert value.requires == frozenset()
    assert value.optional == frozenset()
    assert value.provides == frozenset()
    assert value.environment == frozenset({ENV_LINK})
    assert callable(value.build)
    import inspect

    assert not inspect.iscoroutinefunction(value.build)


def test_build_returns_three_tools_and_one_background(tmp_path, launcher):
    settings = _settings(str(launcher), str(tmp_path / "data"))
    contribution = build(ports={}, settings=settings)
    assert isinstance(contribution, Contribution)
    assert len(contribution.tools) == 3
    assert len(contribution.backgrounds) == 1
    by_name = {offer.reference.name: offer for offer in contribution.tools}
    assert set(by_name) == {"hopa_devices", "hopa_send_task", "hopa_task_status"}
    expected_read_only = {
        "hopa_devices": True,
        "hopa_send_task": False,
        "hopa_task_status": True,
    }
    for name, offer in by_name.items():
        assert offer.reference == ImplementationRef("tool", name, "1")
        assert offer.identity == f"dm-hopa:{name}:1".encode()
        assert offer.read_only is expected_read_only[name]
        # ready() stays true before the background is ever started.
        assert offer.ready() is True
        provider = offer.provider
        assert provider.reference == offer.reference
        assert provider.resource == name
        frozen = freeze_declaration(provider, offer.reference)
        assert isinstance(frozen, str) and frozen
        assert json.loads(frozen) == provider.declaration()
    background = contribution.backgrounds[0]
    assert isinstance(background, BackgroundOffer)
    assert background.ref.name == "hopa-link"
    assert background.ref.version == "1"
    lifecycle = background.lifecycle
    for method in ("start", "stop_accepting", "drain", "close"):
        assert callable(getattr(lifecycle, method))
    assert lifecycle.call_timeout_s == 20.0


def test_build_accepts_assertion_file_and_custom_timeout(tmp_path, launcher):
    data_dir = tmp_path / "data"
    settings = _settings(
        str(launcher),
        str(data_dir),
        table={
            "backend_url": "http://127.0.0.1:8081/",
            "data_dir": str(data_dir),
            "assertion_file": "/tmp/assertion.jwt",
            "call_timeout_s": 3.5,
        },
    )
    contribution = build(ports={}, settings=settings)
    lifecycle = contribution.backgrounds[0].lifecycle
    assert lifecycle.call_timeout_s == 3.5
    argv = lifecycle._argv
    assert argv[0] == str(launcher)
    assert "--data-dir" in argv and str(data_dir) in argv
    assert "--backend" in argv and "http://127.0.0.1:8081/" in argv
    assert "--assertion-file" in argv and "/tmp/assertion.jwt" in argv
    assert "--issuer-url" not in argv


def test_build_passes_issuer_url_to_link_host(tmp_path, launcher):
    settings = _settings(str(launcher), str(tmp_path / "data"))
    lifecycle = build(ports={}, settings=settings).backgrounds[0].lifecycle
    argv = lifecycle._argv
    assert "--issuer-url" in argv and "http://127.0.0.1:18094" in argv
    assert "--assertion-file" not in argv


@pytest.mark.parametrize(
    ("env", "table"),
    [
        # missing DIGITALMATE_HOPA_LINK
        (None, None),
        # blank or relative launcher
        ("", None),
        ("relative/hopa-link-host", None),
        # missing/invalid settings keys
        ("__default__", {}),
        ("__default__", {"data_dir": "/tmp/data", "issuer_url": "http://127.0.0.1:18094"}),
        ("__default__", {"backend_url": "", "data_dir": "/tmp/data", "issuer_url": "http://127.0.0.1:18094"}),
        ("__default__", {"backend_url": "not-a-url", "data_dir": "/tmp/data", "issuer_url": "http://127.0.0.1:18094"}),
        ("__default__", {"backend_url": "http://127.0.0.1:8081", "issuer_url": "http://127.0.0.1:18094"}),
        ("__default__", {"backend_url": "http://127.0.0.1:8081", "data_dir": "relative", "issuer_url": "http://127.0.0.1:18094"}),
        ("__default__", {"backend_url": "http://127.0.0.1:8081", "data_dir": "/tmp/data"}),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "assertion_file": "/tmp/a.jwt",
            },
        ),
        (
            "__default__",
            {"backend_url": "http://127.0.0.1:8081", "data_dir": "/tmp/data", "issuer_url": "bad"},
        ),
        (
            "__default__",
            {"backend_url": "http://127.0.0.1:8081", "data_dir": "/tmp/data", "assertion_file": "  "},
        ),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "call_timeout_s": 0,
            },
        ),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "call_timeout_s": -1,
            },
        ),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "call_timeout_s": "20",
            },
        ),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "call_timeout_s": True,
            },
        ),
        (
            "__default__",
            {
                "backend_url": "http://127.0.0.1:8081",
                "data_dir": "/tmp/data",
                "issuer_url": "http://127.0.0.1:18094",
                "call_timeout_s": math.inf,
            },
        ),
    ],
)
def test_build_fails_on_missing_or_invalid_settings(tmp_path, launcher, env, table):
    if env is None:
        environment = {}
    elif env == "__default__":
        environment = {ENV_LINK: str(launcher)}
    else:
        environment = {ENV_LINK: env}
    if table is None:
        table = {
            "backend_url": "http://127.0.0.1:8081",
            "data_dir": str(tmp_path / "data"),
            "issuer_url": "http://127.0.0.1:18094",
        }
    settings = PluginSettings(environment=environment, table=table)
    with pytest.raises(ValueError):
        build(ports={}, settings=settings)


def test_load_contributors_marks_bad_build_failed_and_loads_valid_plugin(tmp_path, launcher):
    good_table = {
        "backend_url": "http://127.0.0.1:8081",
        "data_dir": str(tmp_path / "data"),
        "issuer_url": "http://127.0.0.1:18094",
    }
    missing = load_contributors(
        builtin=(),
        plugins=(contributor(),),
        ports={},
        environment={},
        tables={"hopa": good_table},
    )
    assert missing.loaded == ()
    assert len(missing.unavailable) == 1
    assert missing.unavailable[0].reason is UnavailableReason.BUILD_FAILED

    missing_setting = load_contributors(
        builtin=(),
        plugins=(contributor(),),
        ports={},
        environment={ENV_LINK: str(launcher)},
        tables={"hopa": {"backend_url": "http://127.0.0.1:8081"}},
    )
    assert missing_setting.loaded == ()
    assert missing_setting.unavailable[0].reason is UnavailableReason.BUILD_FAILED

    loaded = load_contributors(
        builtin=(),
        plugins=(contributor(),),
        ports={},
        environment={ENV_LINK: str(launcher)},
        tables={"hopa": good_table},
    )
    assert loaded.unavailable == ()
    assert loaded.loaded == ("hopa",)
    assert {offer.reference.name for offer in loaded.tools} == {
        "hopa_devices",
        "hopa_send_task",
        "hopa_task_status",
    }
    assert len(loaded.backgrounds) == 1
