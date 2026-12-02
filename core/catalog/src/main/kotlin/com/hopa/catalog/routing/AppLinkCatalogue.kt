package com.hopa.catalog.routing

/**
 * Typed builders for the links HOPA opens on a person's behalf.
 *
 * A builder keeps the parameters in one place instead of asking the model to
 * assemble a URL by hand: the phone number is digits only, the address is
 * encoded, and the result always passes [AppLinks].
 */
object AppLinkCatalogue {

    fun mapsRoute(destination: String): String =
        "https://www.google.com/maps/dir/?api=1&destination=" + encode(destination)

    fun whatsAppChat(phone: String, text: String? = null): String {
        val digits = phone.filter { it.isDigit() }
        require(digits.isNotEmpty()) { "a WhatsApp link needs a phone number" }
        val base = "https://wa.me/$digits"
        return if (text.isNullOrBlank()) base else "$base?text=" + encode(text)
    }

    fun telegramUser(user: String): String {
        val name = user.trim().removePrefix("@")
        require(name.isNotEmpty()) { "a Telegram link needs a user name" }
        return "https://t.me/" + encode(name)
    }

    fun uberRide(dropoff: String): String =
        "https://m.uber.com/ul/?action=setPickup&pickup=my_location" +
            "&dropoff[formatted_address]=" + encode(dropoff)

    fun openTable(slug: String): String =
        "https://www.opentable.com/r/" + encode(slug.trim().removePrefix("/"))

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
}
