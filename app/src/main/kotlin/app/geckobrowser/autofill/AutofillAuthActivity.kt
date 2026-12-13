package app.geckobrowser.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.geckobrowser.R
import app.geckobrowser.core.UrlTools
import app.geckobrowser.engine.Vault
import app.geckobrowser.engine.VaultItem
import app.geckobrowser.graph
import app.geckobrowser.ui.BrowserTheme
import kotlinx.coroutines.launch

/**
 * Shown by Android when the person taps a Gecko Browser autofill suggestion. Always asks for a fingerprint
 * or the master password before any login leaves the vault.
 * Modes: "fill" (logins for a known site), "link" (choose which site's login an app may use), "save".
 */
class AutofillAuthActivity : FragmentActivity() {
    private var verified by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val g = graph
        val mode = intent.getStringExtra(EXTRA_MODE) ?: "fill"
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: ""
        val domain = intent.getStringExtra(EXTRA_DOMAIN)
        val links = AutofillLinks(this)
        val appLabel = links.label(pkg)
        setResult(Activity.RESULT_CANCELED)
        setContent {
            val prefs by g.settings.prefs.collectAsState()
            val vaultState by g.vault.state.collectAsState()
            BrowserTheme(prefs) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp)) {
                        Text(when (mode) { "save" -> "Save password?"; "link" -> "Choose a login for $appLabel"; else -> "Fill login" }, style = MaterialTheme.typography.headlineSmall)
                        Text(when (mode) {
                            "save" -> "Save the password you just used in $appLabel" + (domain?.let { " for $it" } ?: "") + " to your Gecko Browser vault."
                            "link" -> "$appLabel hasn't been linked to a website login yet. Pick the login it should use. Only you can link apps, and you can remove links in Settings › Autofill."
                            else -> "For $domain in $appLabel."
                        }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                        when {
                            vaultState == Vault.State.NOT_SET_UP -> Text("Set up the password vault in Gecko Browser first.")
                            !verified -> UnlockPanel(g, vaultState)
                            mode == "save" -> SavePanel(g, pkg, domain, appLabel)
                            else -> PickPanel(g, mode, pkg, domain, links)
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp)) }
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { finish() }) { Text("Cancel") }
                            if (mode != "save") TextButton(onClick = { links.block(pkg); finish() }) { Text("Never for $appLabel") }
                        }
                    }
                }
            }
        }
        lifecycleScope.launch { if (g.vault.state.value != Vault.State.NOT_SET_UP) askBiometric() }
    }

    private suspend fun askBiometric() {
        val g = graph
        val canBio = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        if (!canBio || !g.settings.current.vaultBiometrics || !g.vault.biometricEnrolled()) return
        val locked = g.vault.state.value != Vault.State.UNLOCKED
        val cipher = if (locked) g.vault.unlockCipher() ?: return else null
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                lifecycleScope.launch {
                    if (locked) { val c = result.cryptoObject?.cipher; if (c != null && g.vault.finishBiometricUnlock(c)) verified = true else error = "Fingerprint unlock failed. Use your master password." }
                    else verified = true
                }
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle("Gecko Browser passwords").setNegativeButtonText("Use master password")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
        if (cipher != null) prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) else prompt.authenticate(info)
    }

    @Composable
    private fun UnlockPanel(g: app.geckobrowser.AppGraph, state: Vault.State) {
        var pw by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(pw, { pw = it }, label = { Text("Master password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = pw.isNotEmpty() && !busy, onClick = {
                    busy = true
                    lifecycleScope.launch {
                        val ok = g.vault.unlock(pw.toCharArray())
                        busy = false
                        if (ok) { verified = true; error = null } else {
                            val wait = g.vault.lockoutRemainingMs()
                            error = if (wait > 0) "Too many wrong attempts. Try again in ${(wait + 999) / 1000} seconds." else "Wrong master password."
                        }
                    }
                }) { Icon(Icons.Rounded.Key, null); Text(" Unlock") }
                OutlinedButton(onClick = { lifecycleScope.launch { askBiometric() } }) { Icon(Icons.Rounded.Fingerprint, null); Text(" Fingerprint") }
            }
        }
    }

    @Composable
    private fun PickPanel(g: app.geckobrowser.AppGraph, mode: String, pkg: String, domain: String?, links: AutofillLinks) {
        val items by g.vault.items.collectAsState()
        var q by remember { mutableStateOf("") }
        val list = if (mode == "fill" && domain != null) g.vault.forDomain(UrlTools.host("https://$domain"))
            else items.filter { it.kind == "login" && (q.isBlank() || it.title.contains(q, true) || it.domain.contains(q, true) || it.username.contains(q, true)) }
        Column {
            if (mode == "link") OutlinedTextField(q, { q = it }, label = { Text("Search your logins") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (list.isEmpty()) Text(if (mode == "fill") "No saved login for $domain." else "No logins match.", modifier = Modifier.padding(top = 12.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(list, key = { it.id }) { v ->
                    ListItem(headlineContent = { Text(v.title.ifBlank { v.domain }) }, supportingContent = { Text(v.username.ifBlank { "(no username)" } + " · " + v.domain) },
                        modifier = Modifier.clickable {
                            if (mode == "link") { links.link(pkg, v.domain); links.rememberSignature(pkg) }
                            finishWith(v)
                        })
                }
            }
        }
    }

    @Composable
    private fun SavePanel(g: app.geckobrowser.AppGraph, pkg: String, domain: String?, appLabel: String) {
        var site by remember { mutableStateOf(domain ?: "") }
        val user = intent.getStringExtra(EXTRA_USERNAME) ?: ""
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(site, { site = it.trim() }, label = { Text("Website this login belongs to") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Linking it lets $appLabel use this login next time.") })
            Text("Username: " + user.ifBlank { "(none)" })
            Button(enabled = site.contains('.'), onClick = {
                lifecycleScope.launch {
                    val origin = if (site.startsWith("http")) site else "https://$site"
                    val host = UrlTools.host(origin)
                    val existing = g.vault.items.value.firstOrNull { it.domain == host && it.username == user }
                    g.vault.save((existing ?: VaultItem(title = host, origin = origin)).copy(username = user, password = intent.getStringExtra(EXTRA_PASSWORD) ?: ""))
                    if (pkg !in AutofillLinks.TRUSTED_BROWSERS) { AutofillLinks(this@AutofillAuthActivity).link(pkg, host); AutofillLinks(this@AutofillAuthActivity).rememberSignature(pkg) }
                    setResult(Activity.RESULT_OK); finish()
                }
            }) { Text("Save") }
        }
    }

    @Suppress("DEPRECATION")
    private fun finishWith(v: VaultItem) {
        val users = ids(EXTRA_USER_IDS); val passes = ids(EXTRA_PASS_IDS)
        val pres = RemoteViews(packageName, R.layout.autofill_item).apply { setTextViewText(R.id.autofill_text, v.username.ifBlank { v.title }) }
        val ds = Dataset.Builder(pres)
        users.forEach { ds.setValue(it, AutofillValue.forText(v.username)) }
        passes.forEach { ds.setValue(it, AutofillValue.forText(v.password)) }
        if (users.isEmpty() && passes.isEmpty()) { finish(); return }
        val response = FillResponse.Builder().addDataset(ds.build()).build()
        graph.scope.launch { runCatching { graph.vault.save(v.copy(lastUsedAt = System.currentTimeMillis())) } }
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
        finish()
    }

    @Suppress("DEPRECATION")
    private fun ids(key: String): List<AutofillId> =
        (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayExtra(key, AutofillId::class.java) else intent.getParcelableArrayExtra(key))
            ?.mapNotNull { it as? AutofillId }.orEmpty()

    companion object {
        const val EXTRA_MODE = "mode"; const val EXTRA_PACKAGE = "pkg"; const val EXTRA_DOMAIN = "domain"
        const val EXTRA_USER_IDS = "userIds"; const val EXTRA_PASS_IDS = "passIds"
        const val EXTRA_USERNAME = "username"; const val EXTRA_PASSWORD = "password"
    }
}
