package app.geckobrowser.engine

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import app.geckobrowser.core.KdfParams
import app.geckobrowser.core.SealedBox
import app.geckobrowser.core.UrlTools
import app.geckobrowser.core.VaultCrypto
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.SettingsStore
import app.geckobrowser.data.VaultEntryEntity
import app.geckobrowser.data.VaultMetaEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class VaultItem(
    val id: String = UUID.randomUUID().toString(),
    val kind: String = "login", // login | note
    val title: String = "",
    val origin: String = "",
    val username: String = "",
    val password: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0,
) {
    val domain: String get() = UrlTools.host(origin)
}

/**
 * Encrypted password vault.
 * - A random 256-bit data key encrypts every entry with AES-256-GCM (unique nonce each time).
 * - The data key is stored only wrapped: by an Argon2id key from the master password, and optionally by
 *   an Android Keystore key that can only be used after a biometric check.
 * - The master password is never stored. Decrypted entries live in memory only while unlocked.
 */
class Vault(private val context: Context, private val db: BrowserDb, private val settings: SettingsStore, private val scope: CoroutineScope) {
    enum class State { NOT_SET_UP, LOCKED, UNLOCKED }

    val state = MutableStateFlow(State.LOCKED)
    val items = MutableStateFlow<List<VaultItem>>(emptyList())
    private var dataKey: ByteArray? = null
    private var lockJob: Job? = null
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyAlias = "geckobrowser_vault_bio"

    suspend fun init() {
        state.value = if (db.vault().meta() == null) State.NOT_SET_UP else State.LOCKED
    }

    suspend fun setup(master: CharArray) = withContext(Dispatchers.Default) {
        val key = VaultCrypto.randomBytes(32)
        val salt = VaultCrypto.randomBytes(16)
        val params = KdfParams()
        val kek = VaultCrypto.deriveKey(master, salt, params)
        master.fill(' ')
        val wrapped = VaultCrypto.encrypt(kek, key, AAD)
        kek.fill(0)
        db.vault().putMeta(VaultMetaEntity(salt = VaultCrypto.encodeB64(salt), kdfJson = json.encodeToString(KdfParams.serializer(), params),
            wrappedKey = VaultCrypto.encodeB64(wrapped), createdAt = System.currentTimeMillis()))
        dataKey = key
        items.value = emptyList()
        state.value = State.UNLOCKED
        touch()
    }

    /** Returns false when the master password is wrong. */
    suspend fun unlock(master: CharArray): Boolean = withContext(Dispatchers.Default) {
        val meta = db.vault().meta() ?: return@withContext false
        val params = json.decodeFromString(KdfParams.serializer(), meta.kdfJson)
        val kek = VaultCrypto.deriveKey(master, VaultCrypto.decodeB64(meta.salt), params)
        master.fill(' ')
        try {
            dataKey = VaultCrypto.decrypt(kek, VaultCrypto.decodeB64(meta.wrappedKey), AAD)
            loadItems()
            state.value = State.UNLOCKED
            touch()
            true
        } catch (_: Exception) { false } finally { kek.fill(0) }
    }

    fun lock() {
        dataKey?.fill(0)
        dataKey = null
        items.value = emptyList()
        if (state.value == State.UNLOCKED) state.value = State.LOCKED
        lockJob?.cancel()
    }

    /** Restart the auto-lock timer (called on every vault use). */
    fun touch() {
        lockJob?.cancel()
        val min = settings.current.vaultAutoLockMin
        if (min <= 0) return
        lockJob = scope.launch { delay(min * 60_000L); lock() }
    }

    private suspend fun loadItems() {
        val k = dataKey ?: return
        items.value = db.vault().entries().mapNotNull { e ->
            runCatching { json.decodeFromString(VaultItem.serializer(), String(VaultCrypto.decrypt(k, VaultCrypto.decodeB64(e.blob), e.id.toByteArray()))) }.getOrNull()
        }.sortedBy { it.title.lowercase() }
    }

    suspend fun save(item: VaultItem) = withContext(Dispatchers.Default) {
        val k = dataKey ?: error("Vault is locked")
        val it2 = item.copy(updatedAt = System.currentTimeMillis())
        val blob = VaultCrypto.encrypt(k, json.encodeToString(VaultItem.serializer(), it2).toByteArray(), it2.id.toByteArray())
        db.vault().upsert(VaultEntryEntity(it2.id, VaultCrypto.encodeB64(blob), it2.updatedAt))
        items.value = (items.value.filter { it.id != it2.id } + it2).sortedBy { it.title.lowercase() }
        touch()
    }

    suspend fun delete(id: String) {
        db.vault().delete(id)
        items.value = items.value.filter { it.id != id }
    }

    suspend fun changeMaster(old: CharArray, new: CharArray): Boolean {
        if (!unlock(old)) return false
        val k = dataKey ?: return false
        val salt = VaultCrypto.randomBytes(16)
        val params = KdfParams()
        val kek = VaultCrypto.deriveKey(new, salt, params)
        new.fill(' ')
        val meta = db.vault().meta()!!
        db.vault().putMeta(meta.copy(salt = VaultCrypto.encodeB64(salt), kdfJson = json.encodeToString(KdfParams.serializer(), params),
            wrappedKey = VaultCrypto.encodeB64(VaultCrypto.encrypt(kek, k, AAD))))
        kek.fill(0)
        return true
    }

    // ---------------- biometrics ----------------

    suspend fun biometricEnrolled(): Boolean = db.vault().meta()?.bioWrappedKey != null

    private fun keystoreKey(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .apply { if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) }
            .build()
        g.init(spec)
        return g.generateKey()
    }

    /** Cipher to hand to BiometricPrompt when turning biometrics on (vault must be unlocked). */
    fun enrollCipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keystoreKey(create = true)) }

    suspend fun finishEnroll(authenticated: Cipher) {
        val k = dataKey ?: error("Vault is locked")
        val ct = authenticated.doFinal(k)
        val blob = VaultCrypto.encodeB64(authenticated.iv) + ":" + VaultCrypto.encodeB64(ct)
        db.vault().putMeta(db.vault().meta()!!.copy(bioWrappedKey = blob))
    }

    /** Cipher for biometric unlock, or null if biometrics were never set up or were invalidated. */
    suspend fun unlockCipher(): Cipher? {
        val blob = db.vault().meta()?.bioWrappedKey ?: return null
        val iv = VaultCrypto.decodeB64(blob.substringBefore(':'))
        return try {
            val key = keystoreKey(create = false) ?: return null
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        } catch (_: KeyPermanentlyInvalidatedException) {
            disableBiometrics(); null
        }
    }

    suspend fun finishBiometricUnlock(authenticated: Cipher): Boolean = try {
        val blob = db.vault().meta()?.bioWrappedKey ?: error("no biometric key")
        dataKey = authenticated.doFinal(VaultCrypto.decodeB64(blob.substringAfter(':')))
        loadItems()
        state.value = State.UNLOCKED
        touch()
        true
    } catch (_: Exception) { false }

    suspend fun disableBiometrics() {
        db.vault().meta()?.let { db.vault().putMeta(it.copy(bioWrappedKey = null)) }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(keyAlias) }
    }

    // ---------------- backup ----------------

    suspend fun exportBackup(password: CharArray): String = withContext(Dispatchers.Default) {
        check(state.value == State.UNLOCKED) { "Unlock the vault first" }
        val plain = json.encodeToString(ListSerializer(VaultItem.serializer()), items.value).toByteArray()
        VaultCrypto.toJson(VaultCrypto.seal(password, plain, "vault-backup"))
    }

    suspend fun importBackup(text: String, password: CharArray): Int = withContext(Dispatchers.Default) {
        val box: SealedBox = VaultCrypto.fromJson(text)
        require(box.purpose == "vault-backup") { "This is not a vault backup" }
        val list = json.decodeFromString(ListSerializer(VaultItem.serializer()), String(VaultCrypto.open(password, box)))
        val existing = items.value.map { it.origin + "|" + it.username + "|" + it.password }.toHashSet()
        var n = 0
        list.forEach { if (existing.add(it.origin + "|" + it.username + "|" + it.password)) { save(it.copy(id = UUID.randomUUID().toString())); n++ } }
        n
    }

    suspend fun wipe() {
        lock()
        db.vault().deleteAll()
        db.vault().deleteMeta()
        disableBiometrics()
        state.value = State.NOT_SET_UP
    }

    // ---------------- helpers ----------------

    fun forDomain(domain: String): List<VaultItem> {
        val base = UrlTools.baseDomain("https://$domain")
        return items.value.filter { it.kind == "login" && (it.domain == domain || UrlTools.baseDomain("https://${it.domain}") == base) }
    }

    fun reusedPasswords(): Set<String> =
        items.value.filter { it.kind == "login" && it.password.isNotEmpty() }.groupBy { it.password }.filter { it.value.size > 1 }.values.flatten().map { it.id }.toSet()

    /** Copy without leaving it in clipboard history; cleared automatically. */
    fun copySecret(label: String, value: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, value)
        if (Build.VERSION.SDK_INT >= 24) clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
        cm.setPrimaryClip(clip)
        val sec = settings.current.vaultClipboardClearSec
        if (sec > 0) scope.launch {
            delay(sec * 1000L)
            val cur = cm.primaryClip
            if (cur != null && cur.itemCount > 0 && cur.getItemAt(0).text?.toString() == value) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }

    /** Engine hook: logins are offered only for the page's own site, and only while the vault is unlocked. */
    val autocomplete = object : Autocomplete.StorageDelegate {
        override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>>? {
            if (state.value != State.UNLOCKED) return GeckoResult.fromValue(emptyArray())
            touch()
            return GeckoResult.fromValue(forDomain(UrlTools.host("https://$domain")).map { v ->
                Autocomplete.LoginEntry.Builder().guid(v.id).origin(v.origin.ifEmpty { "https://${v.domain}" })
                    .formActionOrigin(v.origin.ifEmpty { "https://${v.domain}" }).username(v.username).password(v.password).build()
            }.toTypedArray())
        }

        override fun onLoginSave(login: Autocomplete.LoginEntry) {
            if (state.value != State.UNLOCKED) return
            scope.launch {
                val existing = items.value.firstOrNull { it.id == login.guid } ?: items.value.firstOrNull { it.domain == UrlTools.host(login.origin) && it.username == login.username }
                save((existing ?: VaultItem(title = UrlTools.host(login.origin), origin = login.origin)).copy(username = login.username, password = login.password))
            }
        }

        override fun onLoginUsed(login: Autocomplete.LoginEntry, usedFields: Int) {
            val v = items.value.firstOrNull { it.id == login.guid } ?: return
            scope.launch { save(v.copy(lastUsedAt = System.currentTimeMillis())) }
        }
    }

    companion object { private val AAD = "vault-key".toByteArray() }
}
