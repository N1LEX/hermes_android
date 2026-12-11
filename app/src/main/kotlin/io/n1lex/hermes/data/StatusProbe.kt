package io.n1lex.hermes.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

sealed interface ProbeResult {
    data class Ok(val version: String, val authRequired: Boolean, val providers: List<String>) : ProbeResult
    data class Failed(val reason: String) : ProbeResult
}

/** Minimum Hermes the shell is built against (Desktop/Webapp v1.0.0). */
private const val MIN_MAJOR = 1

/** Probes `GET /api/status` — public, pre-auth — before handing the origin to the WebView, so a
 *  wrong address, a stopped gateway or an old Hermes gets a clear native message instead of a
 *  blank page. */
suspend fun probeMachine(origin: String): ProbeResult = withContext(Dispatchers.IO) {
    val conn = (URL("$origin/api/status").openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        instanceFollowRedirects = false
        setRequestProperty("Accept", "application/json")
    }
    try {
        val code = conn.responseCode
        if (code == 502 || code == 503 || code == 504 || code == 530) {
            return@withContext ProbeResult.Failed("Сервер не отвечает (HTTP $code). Hermes gateway остановлен или Webapp выключен.")
        }
        if (code != 200) return@withContext ProbeResult.Failed("Неожиданный ответ сервера: HTTP $code.")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return@withContext ProbeResult.Failed("По этому адресу не Hermes: /api/status вернул не JSON.")
        val version = json.optString("version", "")
        val major = version.substringBefore('.').toIntOrNull()
        if (major == null || major < MIN_MAJOR) {
            return@withContext ProbeResult.Failed(
                "На сервере Hermes ${version.ifBlank { "неизвестной версии" }}. Нужен 1.0.0 или новее: выполните `hermes update`."
            )
        }
        val providers = json.optJSONArray("auth_providers")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }
        } ?: emptyList()
        ProbeResult.Ok(version, json.optBoolean("auth_required", false), providers)
    } catch (e: UnknownHostException) {
        ProbeResult.Failed("Адрес не найден. Проверьте имя сервера и интернет.")
    } catch (e: SocketTimeoutException) {
        ProbeResult.Failed("Сервер не ответил за 10 секунд.")
    } catch (e: SSLException) {
        ProbeResult.Failed("Ошибка HTTPS: ${e.message}")
    } catch (e: IOException) {
        ProbeResult.Failed("Нет соединения: ${e.message ?: e.javaClass.simpleName}")
    } finally {
        conn.disconnect()
    }
}
