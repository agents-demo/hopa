package com.hopa.stores

/**
 * Whether the phone has any way to reach a network model.
 *
 * Wi-Fi and mobile data both count: the phone is offline only when there is
 * no active network carrying the internet capability, not when one transport
 * is off.
 */
class NetworkReachability {
    fun available(hasActiveNetwork: Boolean, hasInternetCapability: Boolean): Boolean =
        hasActiveNetwork && hasInternetCapability
}
