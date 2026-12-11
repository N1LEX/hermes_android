package io.n1lex.hermes.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What another app shared into Hermes (ACTION_SEND / SEND_MULTIPLE), ready for the page. */
data class SharedContent(val text: String?, val files: List<SharedFile>, val skipped: List<String>) {
    val isEmpty get() = text.isNullOrBlank() && files.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", "share")
        text?.let { put("text", it) }
        put("files", JSONArray().apply {
            files.forEach { f -> put(JSONObject().put("name", f.name).put("mime", f.mime).put("data", f.base64)) }
        })
    }
}

data class SharedFile(val name: String, val mime: String, val base64: String)

object ShareReader {
    /** The Webapp stages uploads with a 16 MiB per-file limit. */
    const val MAX_FILE_BYTES = 16L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48L * 1024 * 1024
    private const val MAX_FILES = 10

    fun isShare(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE

    suspend fun read(context: Context, intent: Intent): SharedContent = withContext(Dispatchers.IO) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val text = listOfNotNull(subject?.takeIf { it.isNotBlank() && body?.contains(it) != true }, body)
            .joinToString("\n").ifBlank { null }

        val files = mutableListOf<SharedFile>()
        val skipped = mutableListOf<String>()
        var total = 0L
        for (uri in uris.take(MAX_FILES)) {
            val (name, size) = describe(context, uri)
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', ""))
                ?: "application/octet-stream"
            if ((size ?: 0) > MAX_FILE_BYTES || total + (size ?: 0) > MAX_TOTAL_BYTES) {
                skipped += name
                continue
            }
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        read += n
                        if (read > MAX_FILE_BYTES) return@use null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            }.getOrNull()
            if (bytes == null) {
                skipped += name
                continue
            }
            total += bytes.size
            files += SharedFile(name, mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        skipped += uris.drop(MAX_FILES).map { describe(context, it).first }
        SharedContent(text, files, skipped)
    }

    private fun describe(context: Context, uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
        }
        return (name ?: uri.lastPathSegment ?: "file") to size
    }
}
