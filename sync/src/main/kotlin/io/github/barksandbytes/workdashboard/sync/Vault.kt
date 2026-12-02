package io.github.barksandbytes.workdashboard.sync

import io.github.barksandbytes.leash.sync.StoreCodec
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Protects the data key with the platform: Android Keystore or Windows Data Protection (DPAPI). */
interface KeyWrapper {
    fun wrap(key: ByteArray): ByteArray
    fun unwrap(blob: ByteArray): ByteArray
}

class VaultException(message: String) : IOException(message)

/**
 * Everything the app keeps on disk, encrypted at rest (spec 6.1): a random 256-bit data key,
 * protected by [wrapper], encrypts each file with AES-256-GCM (the file name is authenticated too,
 * so files can't be swapped). Saves are atomic. A key that can't be unlocked stops everything:
 * nothing is ever written over data that couldn't be read.
 */
class Vault(private val dir: File, private val wrapper: KeyWrapper) {
    private val key: ByteArray

    init {
        dir.mkdirs()
        val keyFile = File(dir, KEY_FILE)
        key = if (keyFile.exists()) {
            try {
                wrapper.unwrap(keyFile.readBytes()).also { require(it.size == 32) }
            } catch (e: Exception) {
                throw VaultException("The key for this device's data couldn't be unlocked (${e.message}). Your data has not been changed.")
            }
        } else {
            if (dir.listFiles().orEmpty().any { it.name.endsWith(EXT) }) throw VaultException("This device's data key is missing. Your data has not been changed.")
            randomBytes(32).also { writeAtomic(keyFile, wrapper.wrap(it)) }
        }
    }

    fun seal(plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val iv = randomBytes(12)
        return MAGIC + iv + aesGcm(true, key, iv, plain, aad)
    }

    fun open(sealed: ByteArray, aad: ByteArray? = null): ByteArray {
        if (sealed.size < MAGIC.size + 12 + 16 || !sealed.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw VaultException("Not an encrypted Work Dashboard file")
        return try {
            aesGcm(false, key, sealed.copyOfRange(MAGIC.size, MAGIC.size + 12), sealed.copyOfRange(MAGIC.size + 12, sealed.size), aad)
        } catch (e: Exception) {
            throw VaultException("A saved file was damaged or changed")
        }
    }

    private fun file(name: String): File {
        require(Regex("^[a-z0-9-]{1,40}$").matches(name)) { "Bad file name" }
        return File(dir, name + EXT)
    }

    fun exists(name: String) = file(name).exists()

    fun read(name: String): ByteArray? {
        val f = file(name)
        if (!f.exists()) return null
        return open(f.readBytes(), name.toByteArray())
    }

    fun write(name: String, plain: ByteArray) = writeAtomic(file(name), seal(plain, name.toByteArray()))

    fun readText(name: String) = read(name)?.decodeToString()
    fun writeText(name: String, text: String) = write(name, text.toByteArray())

    /** Seals each frame of Leash's change log with the same key. */
    val codec: StoreCodec = object : StoreCodec {
        override fun seal(plain: ByteArray) = this@Vault.seal(plain, CODEC_AAD)
        override fun open(sealed: ByteArray) = this@Vault.open(sealed, CODEC_AAD)
    }

    /** A plain file in the vault's folder (for Leash's own files). */
    fun path(name: String) = File(dir, name)

    companion object {
        private val MAGIC = "WDV1".toByteArray()
        private val CODEC_AAD = "leash-changes".toByteArray()
        private const val KEY_FILE = "data-key.bin"
        const val EXT = ".wd"

        fun writeAtomic(target: File, bytes: ByteArray) {
            val tmp = File(target.path + ".tmp")
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
