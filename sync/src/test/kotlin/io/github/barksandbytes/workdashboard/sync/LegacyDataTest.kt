package io.github.barksandbytes.workdashboard.sync

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class LegacyDataTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun hchachaMatchesTheDraftVector() {
        val sub = LegacyData.hchacha20(ByteArray(32) { it.toByte() }, hex("000000090000004a0000000031415927"))
        assertEquals("82413b4227b27bfed30e42508a877d73a0f9e4d58a74a853c12ec41326d3ecdc", sub.joinToString("") { "%02x".format(it) })
    }

    /** Sealed by an independent implementation (Python cryptography + HChaCha20), like the earlier app's Rust. */
    private val sealed = hex("57444531404142434445464748494a4b4c4d4e4f50515253545556578a2e00973395993bad7705a09fc1f37708765e4c7536f386afd9817f606f56957d180dcb14eccd3bd4fc499d18e4a25254")
    private val key = ByteArray(32) { (0x80 + it).toByte() }

    @Test
    fun opensTheEarlierAppsDataFile() {
        assertEquals("""{"schemaVersion":1,"projects":[]}""", LegacyData.open(key, sealed).decodeToString())
        val tampered = sealed.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        assertFails { LegacyData.open(key, tampered) }
    }

    @Test
    fun readsFromAFolderAndLeavesItAlone() {
        val dir = Files.createTempDirectory("legacy").toFile()
        assertNull(LegacyData.read(dir, object : KeyWrapper {
            override fun wrap(key: ByteArray) = key
            override fun unwrap(blob: ByteArray) = blob
        }))
        java.io.File(dir, "data.enc").writeBytes(sealed)
        java.io.File(dir, "key.wrapped").writeBytes(key)
        val plain = object : KeyWrapper {
            override fun wrap(key: ByteArray) = key
            override fun unwrap(blob: ByteArray) = blob
        }
        assertEquals("""{"schemaVersion":1,"projects":[]}""", LegacyData.read(dir, plain))
        assertEquals(sealed.toList(), java.io.File(dir, "data.enc").readBytes().toList())
    }
}
