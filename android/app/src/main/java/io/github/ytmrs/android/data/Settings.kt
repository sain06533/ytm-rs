package io.github.ytmrs.android.data

import android.content.Context

/** Small preferences that survive restarts. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The folder (a Storage Access Framework tree URI) downloads are saved into. */
    var downloadTree: String?
        get() = prefs.getString("downloadTree", null)
        set(value) = prefs.edit().putString("downloadTree", value).apply()

    /** Put an album's or playlist's songs in a folder named after it. */
    var perListFolders: Boolean
        get() = prefs.getBoolean("perListFolders", true)
        set(value) = prefs.edit().putBoolean("perListFolders", value).apply()

    /** Put an album in a folder for its artist, inside the folder for the album itself (Artist/Album). */
    var artistFolders: Boolean
        get() = prefs.getBoolean("artistFolders", false)
        set(value) = prefs.edit().putBoolean("artistFolders", value).apply()
}
