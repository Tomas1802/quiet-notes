package dev.quiet.notes

import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** With [LoseAnswers] they arrive, but the connection breaks before the answer. */
private enum class Uploads { Work, Fail, LoseAnswers }

/** A stand-in for Google Drive: a tiny web server that keeps files in memory. */
private class FakeDrive {
    private val door = ServerSocket(0)
    val address = "http://127.0.0.1:${door.localPort}"
    @Volatile var files = listOf<ByteArray>()
    @Volatile var transfers = 0
    @Volatile var shown = Int.MAX_VALUE // how many files a search shows
    @Volatile var failure: Pair<Int, String>? = null
    @Volatile var uploads = Uploads.Work

    init { thread(isDaemon = true) { while (true) door.accept().use(::serve) } }

    private fun row(id: Int) = JSONObject().put("id", "$id").put("trashed", false)
        .put("md5Checksum", MessageDigest.getInstance("MD5").digest(files[id]).joinToString("") { "%02x".format(it) })

    private fun serve(visitor: Socket) {
        val input = visitor.getInputStream().buffered()
        fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) append(c.toChar()) } }
        val (method, address) = line().split(' ')
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0).also { java.io.DataInputStream(input).readFully(it) }
        val (status, answer) = respond(headers["x-http-method-override"] ?: method, URLDecoder.decode(address, "UTF-8"), body, headers["authorization"])
        visitor.getOutputStream().run {
            write("HTTP/1.1 $status X\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(answer)
            flush()
        }
    }

    private fun respond(method: String, address: String, body: ByteArray, key: String?): Pair<Int, ByteArray> {
        fun good(value: Any) = 200 to value.toString().toByteArray()
        failure?.let { (status, why) -> return status to why.toByteArray() }
        if (key != "Bearer key") return 401 to ByteArray(0)
        val id = address.substringBefore('?').substringAfterLast('/').toIntOrNull()
        return when {
            id != null && id >= files.size -> 404 to ByteArray(0)
            id != null && method == "PATCH" -> {
                transfers++
                if (uploads != Uploads.Fail) files = files.mapIndexed { i, old -> if (i == id) body else old }
                if (uploads == Uploads.Work) good(row(id)) else 503 to ByteArray(0)
            }
            id != null && "alt=media" in address -> { transfers++; 200 to files[id] }
            id != null -> good(row(id))
            method == "POST" -> { files = files + ByteArray(0); good(row(files.lastIndex)) }
            "/about" in address -> good(JSONObject().put("user", JSONObject().put("emailAddress", "ana@example.com")))
            else -> good(JSONObject().put("files", JSONArray(files.indices.take(minOf(1, shown)).map(::row))))
        }
    }
}

/** What the app does around the file: keeps notes, and merges what comes in. */
private class Device(drive: FakeDrive, var notes: List<Note> = emptyList()) {
    private val file = DriveFile(drive.address)
    private var seen: Seen? = null
    val texts get() = notes.map { it.text }

    fun sync(key: String = "key") {
        seen = file.exchange(key, seen, { notes }) { now ->
            notes = merge(notes, now.notes, seen?.common(now).orEmpty(), NOW)
            seen = now.copy(sent = notes)
            notes
        }
    }
}

private const val NOW = 1_800_000_000_000L

class DriveFileTest {
    private val drive = FakeDrive()

    @Test fun `two devices share one file`() {
        val phone = Device(drive, listOf(Note(NOW, text = "from phone")))
        val pc = Device(drive, listOf(Note(NOW + 1, text = "from pc")))
        phone.sync()
        pc.sync()
        phone.sync()
        assertEquals(listOf("from phone", "from pc"), phone.texts)
        pc.notes = pc.notes.map { if (it.id == NOW) it.copy(text = "edited on pc", modified = NOW + 50) else it }
        pc.sync()
        phone.sync()
        assertEquals(listOf("edited on pc", "from pc"), phone.texts)
        assertEquals(1, drive.files.size)
    }

    @Test fun `nothing new means no download and no upload`() {
        val phone = Device(drive, listOf(Note(NOW, text = "a")))
        phone.sync()
        val before = drive.transfers
        repeat(3) { phone.sync() }
        assertEquals(before, drive.transfers)
    }

    private fun Device.write(time: Long, text: String) { notes = listOf(Note(NOW, NOW + time, text)) }

    @Test fun `what came in is not new again after a failed upload`() {
        for (edited in listOf("- [ ] milk\n- [ ] eggs\n- [x] tea", "- [ ] milk\n- [ ] eggs")) {
            val drive = FakeDrive()
            val (phone, pc) = List(2) { Device(drive) }
            phone.write(0, "- [ ] milk")
            phone.sync()
            pc.sync()
            pc.write(10, "- [ ] milk\n- [ ] tea")
            pc.sync()
            phone.write(20, "- [ ] milk\n- [ ] eggs")
            drive.uploads = Uploads.Fail
            assertThrows(java.io.IOException::class.java) { phone.sync() }
            assertEquals(listOf("- [ ] milk\n- [ ] tea\n- [ ] eggs"), phone.texts)
            phone.write(30, edited)
            drive.uploads = Uploads.Work
            phone.sync()
            pc.sync()
            assertEquals(listOf(edited), phone.texts)
            assertEquals(listOf(edited), pc.texts)
        }
    }

    @Test fun `unticking counts when the tick arrived without an answer`() {
        val phone = Device(drive)
        phone.write(0, "- [ ] milk")
        phone.sync()
        drive.uploads = Uploads.LoseAnswers
        phone.write(10, "- [x] milk")
        assertThrows(java.io.IOException::class.java) { phone.sync() }
        drive.uploads = Uploads.Work
        phone.write(20, "- [ ] milk")
        phone.sync()
        assertEquals(listOf("- [ ] milk"), phone.texts)
        assertEquals(listOf("- [ ] milk"), decode(drive.files.single()).map { it.text })
    }

    @Test fun `two files become one`() {
        val phone = Device(drive, listOf(Note(NOW, text = "from phone")))
        val pc = Device(drive, listOf(Note(NOW + 1, text = "from pc")))
        drive.shown = 0 // as when both start at the same moment
        phone.sync()
        pc.sync()
        pc.sync()
        assertEquals("keeps using the file it just made", 2, drive.files.size)
        drive.shown = 1
        pc.sync()
        phone.sync()
        assertEquals(listOf("from phone", "from pc"), phone.texts)
    }

    @Test fun `a deleted file is made again`() {
        val phone = Device(drive, listOf(Note(NOW, text = "mine")))
        phone.sync()
        drive.files = emptyList()
        phone.sync()
        assertEquals(listOf("mine"), decode(drive.files.single()).map { it.text })
    }

    @Test fun `a damaged file is never overwritten`() {
        drive.files = listOf("not notes".toByteArray())
        val phone = Device(drive, listOf(Note(NOW, text = "mine")))
        assertThrows(BadFile::class.java) { phone.sync() }
        assertEquals(listOf("mine"), phone.texts)
        assertArrayEquals("not notes".toByteArray(), drive.files.single())
    }

    @Test fun `each kind of trouble is told apart`() {
        val phone = Device(drive, listOf(Note(NOW, text = "mine")))
        assertThrows(BadKey::class.java) { phone.sync(key = "old") }
        drive.failure = 403 to """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}"""
        assertThrows(DriveFull::class.java) { phone.sync() }
        drive.failure = 503 to "busy"
        assertEquals("Google Drive answered 503: busy", assertThrows(java.io.IOException::class.java) { phone.sync() }.message)
        drive.failure = null
        phone.sync()
        assertEquals(1, drive.files.size)
    }

    @Test fun `says whose Drive it is`() = assertEquals("ana@example.com", DriveFile(drive.address).email("key"))
}
