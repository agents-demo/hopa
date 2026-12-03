package com.hopa.feature.capabilities

import android.content.Context
import com.hopa.capabilities.apps.AppFunctionCatalog
import com.hopa.contracts.ports.PackageCatalog
import com.hopa.runlog.store.RunRecorder
import com.hopa.stores.MemoryStore
import com.hopa.stores.NotificationDigest
import com.hopa.stores.SettingsRepository
import com.hopa.stores.SkillStore
import com.hopa.stores.UsageMemoryStore

/** What the capabilities page reads. */
interface CapabilitiesDependencies {
    val context: Context
    val recorder: RunRecorder
    val memory: MemoryStore
    val skills: SkillStore
    val settings: SettingsRepository
    val packages: PackageCatalog
    val appFunctions: AppFunctionCatalog
    val usage: UsageMemoryStore
    val notifications: NotificationDigest
    val grants: com.hopa.catalog.registry.GrantStore
    val notificationActions: NotificationActionPort
    val comparisons: com.hopa.stores.ComparisonStore
    val oauthProviders: com.hopa.stores.OAuthProviderStore
    val linkedAccounts: com.hopa.stores.LinkedAccountStore
    val oauthLink: OAuthLinkPort
    val providerCallBudget: com.hopa.stores.ProviderCallBudget
}
