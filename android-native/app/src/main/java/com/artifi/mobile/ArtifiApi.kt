package com.artifi.mobile

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object ArtifiApi {
    private const val MAX_FILE_BYTES = 10 * 1024 * 1024

    fun nativeLogin(serverUrl: String): String {
        val response = postJson("$serverUrl/api/native-login", JSONObject(), null)
        return response.optString("token").takeIf(String::isNotBlank)
            ?: throw IllegalStateException("Artifi did not create a local session.")
    }

    fun command(serverUrl: String, token: String, workspace: String, text: String): String {
        val prompt = if (workspace == "General") text else "Workspace: $workspace\nUser request: $text"
        val response = postJson(
            "$serverUrl/api/command",
            JSONObject().put("text", prompt),
            token,
        )
        return response.optString("text", "Artifi could not answer that.")
    }

    fun shareUri(resolver: ContentResolver, serverUrl: String, token: String, uri: Uri): String {
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "shared file"
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val bytes = resolver.openInputStream(uri)?.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_FILE_BYTES) throw IllegalArgumentException("Choose a file smaller than 10 MB.")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: throw IllegalArgumentException("Artifi could not read this shared file.")
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val body = JSONObject()
            .put("name", name)
            .put("mime_type", mimeType)
            .put("data", encoded)
        return postJson("$serverUrl/api/file", body, token).optString("text", "File received.")
    }

    fun shareText(serverUrl: String, token: String, text: String): String {
        return shareBytes(serverUrl, token, "shared text.txt", "text/plain", text.toByteArray(Charsets.UTF_8))
    }

    fun shareBytes(serverUrl: String, token: String, name: String, mimeType: String, bytes: ByteArray): String {
        require(bytes.size <= MAX_FILE_BYTES) { "Choose a file smaller than 10 MB." }
        val body = JSONObject()
            .put("name", name)
            .put("mime_type", mimeType)
            .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
        return postJson("$serverUrl/api/file", body, token).optString("text", "File received.")
    }

    private fun postJson(url: String, body: JSONObject, token: String?): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8000
            connection.readTimeout = 45000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(response) }.getOrElse { JSONObject() }
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                throw IllegalStateException(json.optString("error", "Artifi request failed ($code)."))
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}
