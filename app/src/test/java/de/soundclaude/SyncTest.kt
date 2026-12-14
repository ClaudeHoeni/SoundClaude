package de.soundclaude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Cloud im Speicher, zählt Uploads. */
class FakeRemote : Remote {
    val files = HashMap<String, ByteArray>()
    var puts = 0
    override fun get(path: String) = files[path]
    override fun download(path: String, to: File) = to.writeBytes(files[path]!!)
    override fun put(path: String, from: File) { files[path] = from.readBytes(); puts++ }
    override fun putBytes(path: String, b: ByteArray) { files[path] = b; puts++ }
    override fun delete(path: String) { files.keys.removeAll { it.startsWith(path) } }
}

class SyncTest {
    private fun device() = Files.createTempDirectory("dev").toFile()

    private fun makeSong(root: File, id: String, rev: Long, name: String) {
        val d = File(root, id).apply { mkdirs() }
        val s = Song(name).apply { this.rev = rev }
        s.tracks[0].apply { kind = Kind.AUDIO; file = "a1.pcm" }
        File(d, "a1.pcm").writeBytes(byteArrayOf(1, 2, 3, 4))
        File(d, "song.json").writeText(s.toJson().toString())
    }

    private fun name(root: File, id: String) = Song.fromJson(org.json.JSONObject(File(root, "$id/song.json").readText())).name

    @Test fun phoneToWebAndBack() {
        val cloud = FakeRemote()
        val phone = device(); val web = device()
        makeSong(phone, "s1", 100, "Handy")
        Sync(phone, cloud).run()
        assertEquals(listOf("s1"), Sync(web, cloud).run())
        assertEquals("Handy", name(web, "s1"))
        assertTrue(File(web, "s1/a1.pcm").exists())

        makeSong(web, "s1", 200, "Web") // neuere Änderung im Browser
        Sync(web, cloud).run()
        Sync(phone, cloud).run()
        assertEquals("Web", name(phone, "s1"))

        val before = cloud.puts
        Sync(phone, cloud).run()          // nichts geändert: nur index.json
        assertEquals(before + 1, cloud.puts)
    }

    @Test fun deletionSpreads() {
        val cloud = FakeRemote()
        val phone = device(); val web = device()
        makeSong(phone, "s1", 100, "x")
        Sync(phone, cloud).run(); Sync(web, cloud).run()
        File(phone, "s1").deleteRecursively()
        Sync(phone, cloud).markDeleted("s1")
        Sync(phone, cloud).run()
        assertFalse(cloud.files.containsKey("s1/song.json"))
        Sync(web, cloud).run()
        assertFalse(File(web, "s1").exists())
    }
}
