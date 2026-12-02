package io.github.barksandbytes.workdashboard.sync

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.io.File

/**
 * Reads the earlier (Tauri) app's encrypted data so the Kotlin app can bring it over. The earlier app
 * kept `data.enc` = "WDE1" + XChaCha20-Poly1305(24-byte nonce, ciphertext, AAD "WDE1"), under a
 * 32-byte key in `key.wrapped`, wrapped by the same Android Keystore key / Windows DPAPI as this
 * app uses. Read only: the earlier app's files are never changed.
 */
object LegacyData {
    private val MAGIC = "WDE1".toByteArray()

    /** The earlier app's saved JSON from [dir], or null if there is none there. Throws if it can't be read. */
    fun read(dir: File, wrapper: KeyWrapper): String? {
        val data = File(dir, "data.enc")
        val keyFile = File(dir, "key.wrapped")
        if (!data.isFile || !keyFile.isFile) return null
        val key = wrapper.unwrap(keyFile.readBytes())
        require(key.size == 32) { "The earlier app's key is damaged" }
        return open(key, data.readBytes()).decodeToString()
    }

    fun open(key: ByteArray, file: ByteArray): ByteArray {
        require(file.size >= MAGIC.size + 24 + 16 && file.copyOfRange(0, 4).contentEquals(MAGIC)) { "Not the earlier app's data file" }
        val nonce = file.copyOfRange(4, 28)
        val sub = hchacha20(key, nonce.copyOfRange(0, 16))
        val aead = ChaCha20Poly1305()
        aead.init(false, AEADParameters(KeyParameter(sub), 128, ByteArray(4) + nonce.copyOfRange(16, 24), MAGIC))
        val ct = file.copyOfRange(28, file.size)
        val out = ByteArray(aead.getOutputSize(ct.size))
        val n = aead.processBytes(ct, 0, ct.size, out, 0)
        return out.copyOf(n + aead.doFinal(out, n))
    }

    /** HChaCha20 (draft-irtf-cfrg-xchacha): derives the XChaCha20 subkey. */
    fun hchacha20(key: ByteArray, nonce16: ByteArray): ByteArray {
        fun le(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8) or ((b[i + 2].toInt() and 0xff) shl 16) or ((b[i + 3].toInt() and 0xff) shl 24)
        val s = IntArray(16)
        s[0] = 0x61707865; s[1] = 0x3320646e; s[2] = 0x79622d32; s[3] = 0x6b206574
        for (i in 0 until 8) s[4 + i] = le(key, i * 4)
        for (i in 0 until 4) s[12 + i] = le(nonce16, i * 4)
        fun qr(a: Int, b: Int, c: Int, d: Int) {
            s[a] += s[b]; s[d] = (s[d] xor s[a]).rotateLeft(16)
            s[c] += s[d]; s[b] = (s[b] xor s[c]).rotateLeft(12)
            s[a] += s[b]; s[d] = (s[d] xor s[a]).rotateLeft(8)
            s[c] += s[d]; s[b] = (s[b] xor s[c]).rotateLeft(7)
        }
        repeat(10) {
            qr(0, 4, 8, 12); qr(1, 5, 9, 13); qr(2, 6, 10, 14); qr(3, 7, 11, 15)
            qr(0, 5, 10, 15); qr(1, 6, 11, 12); qr(2, 7, 8, 13); qr(3, 4, 9, 14)
        }
        val out = ByteArray(32)
        val words = intArrayOf(s[0], s[1], s[2], s[3], s[12], s[13], s[14], s[15])
        for (i in 0 until 8) for (j in 0 until 4) out[i * 4 + j] = (words[i] ushr (8 * j)).toByte()
        return out
    }
}
