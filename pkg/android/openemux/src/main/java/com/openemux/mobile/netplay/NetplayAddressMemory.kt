package com.openemux.mobile.netplay

import android.content.Context

/**
 * The address of the last host that answered (issue 1104): two people who just played one game and start another
 * type only the new code. Kept in the app's preferences; one address, never a list.
 */
object NetplayAddressMemory {
    private const val KEY = "netplay_last_address"

    /** A stored value as the field shows it: trimmed, or empty when there is none or it is not an address. */
    fun remembered(stored: String?): String {
        val value = stored?.trim().orEmpty()
        // An invite (issue 1278) works once: it is never the address that comes filled in next time.
        return if (NetplayAddress.parse(value) != null && !Invite.looksLikeInvite(value)) value else ""
    }

    private fun prefs(context: Context) = context.getSharedPreferences("openemux", Context.MODE_PRIVATE)

    fun read(context: Context): String = remembered(prefs(context).getString(KEY, null))

    fun save(context: Context, address: String) {
        val value = remembered(address)
        if (value.isNotEmpty()) prefs(context).edit().putString(KEY, value).apply()
    }
}
