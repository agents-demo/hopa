package com.hopa.contracts.ports

data class InstalledApp(
    val packageName: String,
    val label: String,
    /** The version string the phone reports, empty when unknown. */
    val version: String = "",
    /** True for an app that came with the system image. */
    val system: Boolean = false,
)
