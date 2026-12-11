package io.n1lex.hermes.update

import android.content.Context
import io.n1lex.hermes.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AvailableUpdate(val version: String, val apkUrl: String, val pageUrl: String)

/** Checks GitHub Releases for a newer signed APK, at most every [INTERVAL_MS]. Dev/debug builds skip. */
object UpdateChecker {
    private const val PREFS = "updates"
    private const val KEY_LAST = "last_check"
    private const val KEY_SNOOZED = "snoozed_version"
    private const val INTERVAL_MS = 12L * 60 * 60 * 1000

    suspend fun check(context: Context, force: Boolean = false): AvailableUpdate? {
        val current = BuildConfig.VERSION_NAME
        if (BuildConfig.DEBUG || current.contains("dev")) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST, 0) < INTERVAL_MS) return null
        val latest = fetchLatest() ?: return null
        prefs.edit().putLong(KEY_LAST, now).apply()
        if (compareVersions(latest.version, current) <= 0) return null
        if (!force && prefs.getString(KEY_SNOOZED, null) == latest.version) return null
        return latest
    }

    fun snooze(context: Context, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SNOOZED, version).apply()
    }

    private suspend fun fetchLatest(): AvailableUpdate? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(BuildConfig.RELEASES_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            try {
                if (conn.responseCode != 200) return@runCatching null
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val version = json.optString("tag_name").removePrefix("v")
                val assets = json.optJSONArray("assets")
                val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }
                    ?.optString("browser_download_url") ?: return@runCatching null
                AvailableUpdate(version, apk, json.optString("html_url"))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /** Numeric dotted compare; a pre-release suffix (`1.2.0-rc1`) sorts below its release. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        val preA = a.contains('-')
        val preB = b.contains('-')
        return when {
            preA == preB -> 0
            preA -> -1
            else -> 1
        }
    }
}
