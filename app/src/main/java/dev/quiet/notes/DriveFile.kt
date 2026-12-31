package dev.quiet.notes

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

private const val FILE_NAME = "Quiet Notes.json.gz"
private const val CONNECT_MS = 10_000
private const val READ_MS = 30_000

/** Google wants a new key, or a new sign-in if this one is fresh. */
class BadKey : IOException("Google refused the key")
class DriveFull : IOException("Google Drive is full")
private class Gone : IOException("That file was deleted")

/**
 * The Drive file as this app last read or wrote it. [md5] changes whenever the content does. [sent] is what this app sent
 * last: if the answer got lost, the file may hold it after all.
 */
data class Seen(val id: String, val md5: String, val notes: List<Note>, val sent: List<Note> = notes) {
    /** What this device and the file as it is [now] had in common last, or null if this is about another file. */
    fun common(now: Seen): List<Note>? = if (id != now.id) null else if (now.notes == sent) sent else notes
}

/**
 * The notes file in someone's Google Drive. It must follow the same rules as google.rs in the Windows app.
 * The key only opens files these apps made. Every call blocks, so keep them off the main thread.
 */
class DriveFile(private val server: String = "https://www.googleapis.com") {
    private data class Found(val id: String, val md5: String)

    fun email(key: String): String =
        JSONObject(call(key, "/drive/v3/about?fields=user(emailAddress)").decodeToString()).getJSONObject("user").getString("emailAddress")

    /**
     * Reads the file, hands it to [merge], and writes back the answer only if that changed something.
     * [local] is what this phone has now, and [seen] what the last call returned.
     */
    fun exchange(key: String, seen: Seen?, local: () -> List<Note>, merge: (Seen) -> List<Note>): Seen {
        val found = find(key, seen?.id)
        if (seen != null && found == Found(seen.id, seen.md5) && local() == seen.notes) return seen
        val file = found ?: create(key)
        val remote = decode(call(key, "/drive/v3/files/${file.id}?alt=media"))
        val merged = merge(Seen(file.id, file.md5, remote))
        // ponytail: another device can write between the read and this, a second or so. Its next sync puts back what this
        // overwrote, except in a note that both changed: there the newest version wins. A file per device would solve that.
        val md5 = if (merged == remote) file.md5 else write(key, file.id, encode(merged)).md5
        return Seen(file.id, md5, merged)
    }

    /**
     * The oldest notes file, so two devices that each made one end up sharing it.
     * [known] is one this app just used, in case Drive's search doesn't show it yet.
     */
    private fun find(key: String, known: String?): Found? {
        val search = URLEncoder.encode("trashed = false and 'me' in owners", "UTF-8")
        val files = json(call(key, "/drive/v3/files?q=$search&orderBy=createdTime&pageSize=1&fields=files(id,md5Checksum)")).getJSONArray("files")
        if (files.length() > 0) return found(files.getJSONObject(0))
        if (known == null) return null
        return try {
            json(call(key, "/drive/v3/files/$known?fields=id,md5Checksum,trashed")).takeIf { !it.optBoolean("trashed") }?.let(::found)
        } catch (e: Gone) {
            null
        }
    }

    /** An empty file, which counts as no notes. If the first write fails, the next sync fills it. */
    private fun create(key: String): Found {
        val about = JSONObject().put("name", FILE_NAME).put("mimeType", "application/gzip")
        return found(json(call(key, "/drive/v3/files?fields=id,md5Checksum", about.toString().toByteArray(), "application/json")))
    }

    private fun write(key: String, id: String, bytes: ByteArray): Found =
        found(json(call(key, "/upload/drive/v3/files/$id?uploadType=media&fields=id,md5Checksum", bytes, "application/gzip", replace = true)))

    private fun json(bytes: ByteArray) = JSONObject(bytes.decodeToString())

    private fun found(row: JSONObject) = Found(row.getString("id"), row.optString("md5Checksum"))

    private fun call(key: String, path: String, body: ByteArray? = null, type: String? = null, replace: Boolean = false): ByteArray {
        val connection = URL(server + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_MS
            connection.readTimeout = READ_MS
            connection.useCaches = false
            connection.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                if (replace) connection.setRequestProperty("X-HTTP-Method-Override", "PATCH") // Java's own client can't send PATCH
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status in 200..299) return connection.inputStream.use { it.readCapped() }
            val why = connection.errorStream?.use { it.readCapped().decodeToString() }.orEmpty()
            throw when {
                status == 401 -> BadKey()
                status == 404 -> Gone()
                "storageQuotaExceeded" in why -> DriveFull()
                else -> IOException("Google Drive answered $status: $why")
            }
        } finally {
            connection.disconnect()
        }
    }
}
