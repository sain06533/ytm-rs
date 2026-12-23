// SPDX-License-Identifier: GPL-3.0-only
//
// Reading a Cookie header pasted from browser DevTools. Follows `normalize_cookie_header`
// in ytm-rs (src/ui/account.rs) by grapedjuice (now Aeri): https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

object Cookies {
    /**
     * The Cookie header as pasted, without an optional `Cookie:` prefix or outer quotes. Cookies
     * hold no spaces, and a one-line paste box turns line breaks into spaces, so a header copied
     * over several lines is put back together at each space: with "; " where a new cookie
     * (`name=...`) starts, and as it is where it broke inside one.
     */
    fun normalizeHeader(raw: String): String {
        var header = unquote(raw.trim())
        val colon = header.indexOf(':')
        if (colon >= 0 && header.substring(0, colon).trim().equals("cookie", ignoreCase = true)) {
            header = unquote(header.substring(colon + 1).trim())
        }
        val out = StringBuilder()
        for (part in header.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val eq = part.indexOf('=')
            val newCookie = eq > 0 && part.substring(0, eq).all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it in "_-." }
            if (newCookie && out.isNotEmpty() && !out.endsWith(";")) out.append(';')
            if (out.endsWith(";")) out.append(' ')
            out.append(part)
        }
        return out.toString()
    }

    private fun unquote(s: String): String =
        if (s.length >= 2 && s.startsWith('"') && s.endsWith('"')) s.substring(1, s.length - 1).trim() else s
}
