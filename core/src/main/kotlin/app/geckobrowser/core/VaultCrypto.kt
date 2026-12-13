package app.geckobrowser.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Argon2id settings. Memory is kept modest so low-RAM phones can unlock in about a second. */
@Serializable
data class KdfParams(val memoryKiB: Int = 32 * 1024, val iterations: Int = 3, val parallelism: Int = 1)

/** A password-sealed blob: used for the vault check value, encrypted backups and encrypted session packages. */
@Serializable
data class SealedBox(
    val format: String = "geckobrowser-sealed",
    val version: Int = 1,
    val kdf: String = "argon2id",
    val params: KdfParams = KdfParams(),
    val salt: String,
    val nonce: String,
    val cipherText: String,
    val purpose: String = "",
)

object VaultCrypto {
    private val random = SecureRandom()
    private val b64 = Base64.getEncoder()
    private val b64d = Base64.getDecoder()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    /** Argon2id(password, salt) -> 256-bit key. The password array is wiped by the caller. */
    fun deriveKey(password: CharArray, salt: ByteArray, p: KdfParams = KdfParams()): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(p.memoryKiB)
            .withIterations(p.iterations)
            .withParallelism(p.parallelism)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(32)
        val pwBytes = String(password).toByteArray(Charsets.UTF_8)
        try { gen.generateBytes(pwBytes, out) } finally { pwBytes.fill(0) }
        return out
    }

    /** AES-256-GCM with a fresh 96-bit nonce. Returns nonce || cipherText+tag. */
    fun encrypt(key: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val nonce = randomBytes(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        if (aad != null) c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    fun decrypt(key: ByteArray, box: ByteArray, aad: ByteArray? = null): ByteArray {
        require(box.size > 12 + 16) { "Damaged data" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, box, 0, 12))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(box, 12, box.size - 12)
    }

    fun seal(password: CharArray, plain: ByteArray, purpose: String, params: KdfParams = KdfParams()): SealedBox {
        val salt = randomBytes(16)
        val key = deriveKey(password, salt, params)
        try {
            val out = encrypt(key, plain, purpose.toByteArray())
            return SealedBox(params = params, salt = b64.encodeToString(salt), nonce = b64.encodeToString(out.copyOfRange(0, 12)),
                cipherText = b64.encodeToString(out.copyOfRange(12, out.size)), purpose = purpose)
        } finally { key.fill(0) }
    }

    /** Throws [javax.crypto.AEADBadTagException] when the password is wrong or the file was changed. */
    fun open(password: CharArray, box: SealedBox): ByteArray {
        require(box.kdf == "argon2id") { "Unsupported key derivation: ${box.kdf}" }
        val key = deriveKey(password, b64d.decode(box.salt), box.params)
        try {
            return decrypt(key, b64d.decode(box.nonce) + b64d.decode(box.cipherText), box.purpose.toByteArray())
        } finally { key.fill(0) }
    }

    fun toJson(box: SealedBox): String = json.encodeToString(SealedBox.serializer(), box)
    fun fromJson(text: String): SealedBox = json.decodeFromString(SealedBox.serializer(), text)
    fun encodeB64(b: ByteArray): String = b64.encodeToString(b)
    fun decodeB64(s: String): ByteArray = b64d.decode(s)
}

object PasswordTools {
    private val random = SecureRandom()
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?"
    private const val AMBIGUOUS_EXTRA_LOWER = "l"
    private const val AMBIGUOUS_EXTRA_UPPER = "IO"
    private const val AMBIGUOUS_DIGITS = "01"

    fun generate(length: Int = 20, upper: Boolean = true, digits: Boolean = true, symbols: Boolean = true, avoidAmbiguous: Boolean = true): String {
        val sets = buildList {
            add(LOWER + if (avoidAmbiguous) "" else AMBIGUOUS_EXTRA_LOWER)
            if (upper) add(UPPER + if (avoidAmbiguous) "" else AMBIGUOUS_EXTRA_UPPER)
            if (digits) add(DIGITS + if (avoidAmbiguous) "" else AMBIGUOUS_DIGITS)
            if (symbols) add(SYMBOLS)
        }
        val len = length.coerceIn(sets.size, 128)
        val all = sets.joinToString("")
        val chars = CharArray(len)
        sets.forEachIndexed { i, s -> chars[i] = s[random.nextInt(s.length)] } // at least one of each chosen kind
        for (i in sets.size until len) chars[i] = all[random.nextInt(all.length)]
        for (i in len - 1 downTo 1) { val j = random.nextInt(i + 1); val t = chars[i]; chars[i] = chars[j]; chars[j] = t }
        return String(chars)
    }

    private val COMMON = setOf("password", "123456", "12345678", "qwerty", "abc123", "111111", "123123", "letmein", "iloveyou",
        "admin", "welcome", "monkey", "dragon", "football", "sunshine", "princess", "password1", "123456789", "qwerty123", "000000")

    data class Strength(val score: Int, val label: String, val bits: Double, val hints: List<String>)

    fun strength(pw: String): Strength {
        if (pw.isEmpty()) return Strength(0, "Empty", 0.0, listOf("Enter a password"))
        val hints = mutableListOf<String>()
        var pool = 0
        if (pw.any { it.isLowerCase() }) pool += 26
        if (pw.any { it.isUpperCase() }) pool += 26
        if (pw.any { it.isDigit() }) pool += 10
        if (pw.any { !it.isLetterOrDigit() }) pool += 32
        var bits = pw.length * Math.log(pool.coerceAtLeast(1).toDouble()) / Math.log(2.0)
        if (pw.lowercase() in COMMON) { bits = 5.0; hints += "This is one of the most common passwords" }
        if (Regex("(.)\\1{2,}").containsMatchIn(pw)) { bits *= 0.8; hints += "Avoid repeated characters" }
        if (hasSequence(pw)) { bits *= 0.8; hints += "Avoid sequences like abc or 123" }
        if (pw.length < 12) hints += "Use at least 12 characters"
        val score = when { bits < 28 -> 0; bits < 40 -> 1; bits < 60 -> 2; bits < 80 -> 3; else -> 4 }
        val label = listOf("Very weak", "Weak", "Fair", "Strong", "Very strong")[score]
        return Strength(score, label, bits, hints)
    }

    private fun hasSequence(pw: String): Boolean {
        val s = pw.lowercase()
        for (i in 0 until s.length - 2) {
            val a = s[i].code; val b = s[i + 1].code; val c = s[i + 2].code
            if (b - a == 1 && c - b == 1) return true
        }
        return false
    }
}
