package io.n1lex.hermes.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.dataStore by preferencesDataStore(name = "machines")

/** The Hermes machine (gateway Webapp origin) this shell opens. One for now; the Webapp itself
 *  reaches other machines through Settings → Machines. */
class MachineStore(private val context: Context) {
    private val urlKey = stringPreferencesKey("machine_url")

    suspend fun url(): String? = context.dataStore.data.first()[urlKey]

    suspend fun save(url: String) {
        context.dataStore.edit { it[urlKey] = url }
    }

    suspend fun clear() {
        context.dataStore.edit { it.remove(urlKey) }
    }
}

/** Normalises what the user typed into an origin: https:// by default, no path, no trailing slash. */
fun normalizeMachineUrl(raw: String): String? {
    var s = raw.trim()
    if (s.isEmpty()) return null
    if (!s.contains("://")) s = "https://$s"
    val uri = runCatching { android.net.Uri.parse(s) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "http") return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val port = if (uri.port > 0) ":${uri.port}" else ""
    return "$scheme://$host$port"
}
