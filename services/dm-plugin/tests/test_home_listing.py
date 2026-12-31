"""Each declaration is accepted and each tool appears in Home's tool-list build."""
from __future__ import annotations

from types import SimpleNamespace

from dm_hopa.plugin import ENV_LINK, build
from server.plugin_gateway.loading import PluginSettings, freeze_declaration


def _profiles(names):
    normal = SimpleNamespace(
        name="normal",
        enabled=True,
        tools=tuple((name, "1") for name in names),
    )
    return (normal,)


def test_home_tool_list_build_contains_all_three_tools(tmp_path, launcher):
    settings = PluginSettings(
        environment={ENV_LINK: str(launcher)},
        table={
            "backend_url": "http://127.0.0.1:8081",
            "data_dir": str(tmp_path / "data"),
            "issuer_url": "http://127.0.0.1:18094",
        },
    )
    contribution = build(ports={}, settings=settings)
    offers = contribution.tools
    for offer in offers:
        frozen = freeze_declaration(offer.provider, offer.reference)
        assert isinstance(frozen, str) and frozen

    profiles = _profiles(("hopa_devices", "hopa_send_task", "hopa_task_status"))

    from server.entry import _home_normal_plugin_tools

    normal_tools = _home_normal_plugin_tools(offers, profiles)
    assert set(normal_tools) == {"hopa_send_task"}
    assert normal_tools["hopa_send_task"] == offers_map(offers)["hopa_send_task"].provider.declaration()

    from dm_hive_beebou.assembly import home_plugin_reads

    reads = home_plugin_reads(offers, profiles)
    assert "hopa_devices" in reads
    assert "hopa_task_status" in reads
    assert "hopa_send_task" not in reads
    providers = offers_map(offers)
    assert reads["hopa_devices"] == providers["hopa_devices"].provider.declaration()
    assert reads["hopa_task_status"] == providers["hopa_task_status"].provider.declaration()


def offers_map(offers):
    return {offer.reference.name: offer for offer in offers}
