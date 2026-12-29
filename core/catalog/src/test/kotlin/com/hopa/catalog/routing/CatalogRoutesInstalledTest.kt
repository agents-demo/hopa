package com.hopa.catalog.routing

import com.hopa.contracts.ports.InstalledApp
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.data.CatalogApp
import com.hopa.catalog.data.CatalogTarget
import com.hopa.catalog.store.CatalogSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.hopa.catalog.testing.TestCatalog

class CatalogRoutesInstalledTest {
    private val installed = listOf(
        InstalledApp(packageName = "tv.danmaku.bili", label = "Bilibili"),
        InstalledApp(packageName = "com.android.settings", label = "Settings"),
    )

    private fun targets(
        installed: List<InstalledApp> = emptyList(),
        platform: String = "",
        knowledge: CatalogSnapshot = TestCatalog.value,
    ) = CatalogRoutes.targets(installed, platform, knowledge)

    @Test
    fun a_supplied_knowledge_replaces_the_bundled_catalog() {
        val empty = CatalogTarget(id = "", detail = "", verified = false)
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = listOf(
                CatalogApp(
                    id = "tiny",
                    display = "Tiny",
                    aliases = emptyList(),
                    purpose = "",
                    actions = emptyList(),
                    harmonyos = empty,
                    android = CatalogTarget("com.tiny", "", true),
                    windows = empty,
                ),
            ),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )

        val routes = targets(platform = "android", knowledge = knowledge)

        assertEquals(listOf("tiny"), routes.map { it.name })
        assertEquals("com.tiny", routes.single().bundle)
    }

    @Test
    fun android_uses_the_catalog_package_when_the_phone_has_it() {
        val bilibili = targets(installed, platform = "android")
            .first { it.name == "bilibili" }
        assertEquals("tv.danmaku.bili", bilibili.bundle)
    }

    @Test
    fun the_harmony_bundle_is_not_offered_to_android_or_windows() {
        val harmony = targets(platform = "harmonyos")
            .first { it.name == "bilibili" }
        assertTrue(harmony.bundle.isNotEmpty())
        assertTrue(harmony.bundle != "tv.danmaku.bili")

        val windows = targets(platform = "windows")
            .first { it.name == "bilibili" }
        assertEquals("", windows.bundle)
    }

    @Test
    fun an_app_with_no_android_target_stays_empty() {
        val discord = targets(platform = "android")
            .first { it.name == "discord" }
        assertEquals("", discord.bundle)
    }

    @Test
    fun an_unconfirmed_package_is_used_only_when_the_phone_has_it() {
        val without = targets(platform = "android")
            .first { it.name == "bilibili" }
        assertEquals("", without.bundle)

        val catalog = targets(installed, platform = "android")
            .first { it.name == "bilibili" }
        assertEquals("tv.danmaku.bili", catalog.bundle)
    }

    @Test
    fun an_unknown_platform_gets_no_launch_target() {
        val bilibili = targets(installed)
            .first { it.name == "bilibili" }
        assertEquals("", bilibili.bundle)
    }

    @Test
    fun an_installed_app_outside_the_catalog_can_be_routed() {
        val phone = installed + InstalledApp(packageName = "com.ubercab", label = "Uber")
        val catalog = targets(phone, platform = "android")
        val all = CatalogRoutes.withInstalled(catalog, phone) { it.packageName == "com.ubercab" }

        val uber = all.first { it.bundle == "com.ubercab" }
        assertEquals("Uber", uber.display)
        assertEquals("ready", uber.status)
    }

    @Test
    fun an_installed_app_outside_the_catalog_is_added_only_when_asked() {
        val phone = installed + InstalledApp(packageName = "com.ubercab", label = "Uber")
        val catalog = targets(phone, platform = "android")
        val all = CatalogRoutes.withInstalled(catalog, phone) { false }

        assertTrue(all.none { it.bundle == "com.ubercab" })
    }

    @Test
    fun a_catalogued_installed_app_is_not_added_twice() {
        val catalog = targets(installed, platform = "android")
        val all = CatalogRoutes.withInstalled(catalog, installed) { it.packageName == "tv.danmaku.bili" }

        assertEquals(1, all.count { it.bundle == "tv.danmaku.bili" })
    }

    @Test
    fun a_catalog_app_matches_an_installed_label_with_extra_words() {
        val empty = CatalogTarget(id = "", detail = "", verified = false)
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = listOf(
                CatalogApp(
                    id = "files",
                    display = "Files",
                    aliases = emptyList(),
                    purpose = "",
                    actions = emptyList(),
                    harmonyos = empty,
                    android = CatalogTarget("com.google.android.documentsui", "", false),
                    windows = empty,
                ),
            ),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        val phone = listOf(InstalledApp("com.sec.android.app.myfiles", "My Files"))

        val files = targets(phone, platform = "android", knowledge = knowledge).single()

        assertEquals("com.sec.android.app.myfiles", files.bundle)
        assertEquals("ready", files.status)
    }

    @Test
    fun the_router_hint_names_the_android_package() {
        val route = AppRouter.route("open bilibili", targets(installed, platform = "android"))
        assertTrue(RouterHint.text(route).contains("\"app\":\"tv.danmaku.bili\""))
    }

    @Test
    fun the_router_hint_refuses_a_target_it_does_not_have() {
        val route = AppRouter.route("open discord", targets(platform = "android"))
        assertTrue(RouterHint.text(route).contains("no launch target is verified"))
    }
}
