package io.github.barksandbytes.workdashboard.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal val random = SecureRandom()
internal fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

private fun pbkdf2(passphrase: String, salt: ByteArray, iterations: Int, bits: Int = 256): ByteArray {
    val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, bits)
    return try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
        spec.clearPassword()
    }
}

internal fun aesGcm(encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray, aad: ByteArray? = null): ByteArray {
    val c = Cipher.getInstance("AES/GCM/NoPadding")
    c.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    if (aad != null) c.updateAAD(aad)
    return c.doFinal(data)
}

class BackupException(message: String) : Exception(message)

/**
 * Encrypted backup files (spec 3.7, 6.4), the same format as the earlier app's: PBKDF2-SHA-256
 * (600,000 rounds) derives an AES-256-GCM key from a passphrase, and the JSON header is
 * authenticated too. Backups from the earlier app open here.
 */
object Backup {
    const val MIN_PASSPHRASE = 8
    const val ITERATIONS = 600_000
    private const val FORMAT = "work-dashboard-backup"
    private val json = Json
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()

    fun create(plainJson: String, passphrase: String, iterations: Int = ITERATIONS, now: Instant = Instant.now()): ByteArray {
        if (passphrase.length < MIN_PASSPHRASE) throw BackupException("Use a passphrase of at least $MIN_PASSPHRASE characters.")
        val salt = randomBytes(16)
        val iv = randomBytes(12)
        val header = JsonObject(
            linkedMapOf(
                "format" to JsonPrimitive(FORMAT),
                "v" to JsonPrimitive(1),
                "created" to JsonPrimitive(now.toString()),
                "kdf" to JsonObject(linkedMapOf("name" to JsonPrimitive("PBKDF2"), "hash" to JsonPrimitive("SHA-256"), "iterations" to JsonPrimitive(iterations), "salt" to JsonPrimitive(b64.encodeToString(salt)))),
                "cipher" to JsonObject(linkedMapOf("name" to JsonPrimitive("AES-GCM"), "iv" to JsonPrimitive(b64.encodeToString(iv)))),
            ),
        )
        val headerText = json.encodeToString(JsonObject.serializer(), header)
        val ct = aesGcm(true, pbkdf2(passphrase, salt, iterations), iv, plainJson.toByteArray(), headerText.toByteArray())
        return json.encodeToString(JsonObject.serializer(), JsonObject(header + ("data" to JsonPrimitive(b64.encodeToString(ct))))).toByteArray()
    }

    data class Opened(val json: String, val created: String?)

    fun open(bytes: ByteArray, passphrase: String): Opened {
        val notBackup = BackupException("That file isn't a Work Dashboard backup.")
        val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()).jsonObject }.getOrElse { throw notBackup }
        val kdf = doc["kdf"] as? JsonObject ?: throw notBackup
        val cipher = doc["cipher"] as? JsonObject ?: throw notBackup
        if (doc["format"]?.jsonPrimitive?.content != FORMAT || doc["v"]?.jsonPrimitive?.intOrNull != 1 ||
            kdf["name"]?.jsonPrimitive?.content != "PBKDF2" || cipher["name"]?.jsonPrimitive?.content != "AES-GCM"
        ) throw notBackup
        val iterations = runCatching { kdf["iterations"]!!.jsonPrimitive.int }.getOrNull()
        if (iterations == null || iterations < 100_000 || iterations > 10_000_000) throw BackupException("The backup file is damaged.")
        val header = JsonObject(doc.filterKeys { it != "data" })
        val plain = try {
            val key = pbkdf2(passphrase, unb64.decode(kdf["salt"]!!.jsonPrimitive.content), iterations)
            aesGcm(false, key, unb64.decode(cipher["iv"]!!.jsonPrimitive.content), unb64.decode(doc["data"]!!.jsonPrimitive.content), json.encodeToString(JsonObject.serializer(), header).toByteArray())
        } catch (e: Exception) {
            throw BackupException("Wrong passphrase, or the file was changed.")
        }
        return Opened(plain.decodeToString(), doc["created"]?.jsonPrimitive?.content)
    }
}

/**
 * Passcodes for app lock and kiosk mode (spec 3.7, 12.8): only a salted PBKDF2-SHA-256 hash is
 * stored, on this device only. The same format as the earlier app's, so its passcodes still work.
 */
object Passcodes {
    const val MIN_PASSCODE = 4
    const val MAX_TRIES = 5
    const val BLOCK_MS = 5 * 60 * 1000L
    private const val ITERATIONS = 200_000

    data class Record(val salt: String, val hash: String, val iterations: Int)
    data class Check(val ok: Boolean, val fails: Int, val until: Long, val waitMs: Long)

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun hash(passcode: String, iterations: Int = ITERATIONS): Record {
        require(passcode.length >= MIN_PASSCODE) { "Use at least $MIN_PASSCODE characters." }
        val salt = randomBytes(16)
        return Record(hex(salt), hex(pbkdf2(passcode, salt, iterations)), iterations)
    }

    fun valid(r: Record?): Boolean = r != null && Regex("^[0-9a-f]{32}$").matches(r.salt) && Regex("^[0-9a-f]{64}$").matches(r.hash) && r.iterations in 10_000..5_000_000

    /** Checks [passcode]; after [MAX_TRIES] wrong tries in a row, entry is blocked for [BLOCK_MS]. */
    fun check(r: Record, passcode: String, fails: Int, until: Long, now: Long = System.currentTimeMillis()): Check {
        if (until != 0L && now < until) return Check(false, fails, until, until - now)
        val ok = MessageDigest.isEqual(pbkdf2(passcode, unhex(r.salt), r.iterations), unhex(r.hash))
        if (ok) return Check(true, 0, 0, 0)
        val f = fails + 1
        return if (f >= MAX_TRIES) Check(false, 0, now + BLOCK_MS, BLOCK_MS) else Check(false, f, 0, 0)
    }
}
