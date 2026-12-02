package io.github.barksandbytes.workdashboard.sync

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SecurityTest {
    /** Made by the earlier app's backup.js (node), passphrase "correct horse". */
    private val oldBackup = """{"format":"work-dashboard-backup","v":1,"created":"2026-11-30T12:00:00.000Z","kdf":{"name":"PBKDF2","hash":"SHA-256","iterations":100000,"salt":"YC5QGDrnjijbO9MiSINTPQ=="},"cipher":{"name":"AES-GCM","iv":"+CHnruhJOA7V5Ybr"},"data":"e6+TwDXxwtohcWVTgcWtAibI0leUG2hHf7YNc79rcrl5GsU4LrkVmKQVGBF0XBSLdPEftp1x8C3JPndE3Di+Gaw8zvklJ2uWe9n0VF53nqxoWVrOl52q604xCIjUmxL4J/A+nCrK+N3XOSgo6HR92ZK4ZuI8LXLfB83VfsMnX3timB/k403zKhQHPSs0vgn2g1fzkXZkg1lP5n1E0vb6vrbWGDm69oVBC0Va1Q86Osb6Dfzjz+JI18ceXiA6q6gvPg4F7f776cL5IEBaq+mqB1NprYVAVU5ukzy2khbAOO8pZSIOwcrW1kw="}"""

    @Test
    fun opensTheEarlierAppsBackups() {
        val opened = Backup.open(oldBackup.toByteArray(), "correct horse")
        assertTrue(opened.json.contains("Vane fixture"))
        assertEquals("2026-11-30T12:00:00.000Z", opened.created)
        assertFailsWith<BackupException> { Backup.open(oldBackup.toByteArray(), "wrong horse") }
        // The header is authenticated: changing it breaks the file.
        assertFailsWith<BackupException> { Backup.open(oldBackup.replace("12:00:00.000Z", "13:00:00.000Z").toByteArray(), "correct horse") }
    }

    @Test
    fun backupRoundTrip() {
        val bytes = Backup.create("""{"hello":"world"}""", "a long passphrase", iterations = 100_000)
        assertEquals("""{"hello":"world"}""", Backup.open(bytes, "a long passphrase").json)
        assertFailsWith<BackupException> { Backup.create("{}", "short") }
        assertFailsWith<BackupException> { Backup.open("not json".toByteArray(), "a long passphrase") }
    }

    @Test
    fun passcodesFromTheEarlierAppStillWork() {
        val old = Passcodes.Record("65222e25f343dfdef5d00e70ddf5afa4", "835fb7f5f13a8c319cd868ff295fa7c9c3c9d75a150b95305b64ab3a0181e3cd", 10000)
        assertTrue(Passcodes.check(old, "1234", 0, 0).ok)
        assertFalse(Passcodes.check(old, "4321", 0, 0).ok)
    }

    @Test
    fun fiveWrongTriesBlockEntry() {
        val r = Passcodes.hash("2468", iterations = 10_000)
        assertTrue(Passcodes.valid(r))
        var fails = 0
        var until = 0L
        repeat(5) {
            val c = Passcodes.check(r, "0000", fails, until, now = 1_000)
            fails = c.fails; until = c.until
        }
        assertEquals(1_000 + Passcodes.BLOCK_MS, until)
        assertFalse(Passcodes.check(r, "2468", fails, until, now = 2_000).ok, "blocked even with the right passcode")
        assertTrue(Passcodes.check(r, "2468", fails, until, now = until + 1).ok)
    }

    private object XorWrapper : KeyWrapper {
        override fun wrap(key: ByteArray) = key.map { (it.toInt() xor 0x55).toByte() }.toByteArray()
        override fun unwrap(blob: ByteArray) = wrap(blob)
    }

    private object BrokenWrapper : KeyWrapper {
        override fun wrap(key: ByteArray) = key
        override fun unwrap(blob: ByteArray): ByteArray = throw IllegalStateException("keystore lost")
    }

    @Test
    fun vaultEncryptsAndRefusesToOverwriteWhatItCantRead() {
        val dir = Files.createTempDirectory("vault").toFile()
        Vault(dir, XorWrapper).writeText("data", "secret projects")
        assertFalse(dir.walk().filter { it.isFile }.any { it.readText(Charsets.ISO_8859_1).contains("secret") })
        assertEquals("secret projects", Vault(dir, XorWrapper).readText("data"))
        // Files can't be swapped for one another.
        Vault(dir, XorWrapper).writeText("other", "x")
        java.io.File(dir, "other.wd").copyTo(java.io.File(dir, "data.wd"), overwrite = true)
        assertFailsWith<VaultException> { Vault(dir, XorWrapper).readText("data") }
        // A key that can't be unlocked stops everything.
        assertFailsWith<VaultException> { Vault(dir, BrokenWrapper) }
        java.io.File(dir, "data-key.bin").delete()
        assertFailsWith<VaultException> { Vault(dir, XorWrapper) }
    }

    @Test
    fun qrCodesHaveAQuietZone() {
        val (size, bits) = qrModules("leash:1:work-dashboard:sync:192.168.1.2:47100:x")
        assertTrue(size >= 25)
        assertFalse(bits[0])
        assertNotEquals(bits.count { it }, 0)
    }
}
