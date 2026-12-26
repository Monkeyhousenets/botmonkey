package com.monkeyhouse.claudebubble.send

import android.annotation.SuppressLint
import android.content.Context

/**
 * "My own server" in the shareable build: the saved address and key. They live in the app-private file
 * shared_prefs/server.xml, which the backup rules leave out. The key is written there and read back only to
 * send; it is never shown, logged or put in a toast.
 */
object ServerSend {
    private const val FILE = "server"
    private const val ADDRESS = "address"
    private const val KEY = "key"
    /** When Check connection last passed for the saved address and key (0 = never). */
    private const val CHECKED_AT = "checked_at"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun address(c: Context) = prefs(c).getString(ADDRESS, "") ?: ""
    fun hasKey(c: Context) = !prefs(c).getString(KEY, null).isNullOrEmpty()
    fun checked(c: Context) = prefs(c).getLong(CHECKED_AT, 0) > 0
    fun server(c: Context) = Server(address(c), prefs(c).getString(KEY, "") ?: "")

    /**
     * Check connection with what is typed ([key] empty = keep the saved one, but only for the same address,
     * so a mistyped address never gets the key). Any change clears the old pass, so nothing sends until this
     * check passes. Off the main thread.
     */
    @SuppressLint("ApplySharedPref")  // on a background thread, and the pass must be on disk before a send reads it
    fun check(c: Context, addressText: String, key: String): Server.Check {
        val address = Server.parse(addressText) ?: return Server.Check(false, Server.BAD_ADDRESS)
        val p = prefs(c)
        val saved = p.getString(KEY, "") ?: ""
        val typed = key.trim()
        val same = p.getString(ADDRESS, "") == address
        if (typed.isEmpty() && saved.isEmpty()) return Server.Check(false, Server.NO_KEY)
        if (typed.isEmpty() && !same) return Server.Check(false, Server.KEY_AGAIN)
        val use = typed.ifEmpty { saved }
        if (!Server.looksLikeKey(use)) return Server.Check(false, Server.BAD_KEY)
        p.edit().putString(ADDRESS, address).putString(KEY, use)
            .apply { if (!same || use != saved) putLong(CHECKED_AT, 0) }.commit()
        val result = Server(address, use).check()
        p.edit().putLong(CHECKED_AT, if (result.ok) System.currentTimeMillis() else 0).commit()
        return result
    }

    /**
     * Connect with Claude's line, after the user said yes to its question: swap the code for the key, save it
     * and check it. A code that isn't accepted leaves the saved connection as it was. Off the main thread.
     */
    fun pair(c: Context, line: PairLine.ToServer): Server.Check {
        val p = Server.pair(line.address, line.code)
        return if (p.key == null) Server.Check(false, p.sentence) else check(c, line.address, p.key)
    }
}
