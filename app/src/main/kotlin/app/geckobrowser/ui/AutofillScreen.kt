package app.geckobrowser.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import app.geckobrowser.autofill.AutofillLinks

/** Settings for filling saved passwords into other apps and browsers (Android Autofill service). */
@Composable
fun AutofillScreen(c: AppController) {
    val ctx = LocalContext.current
    val links = remember { AutofillLinks(ctx) }
    var nonce by remember { mutableIntStateOf(0) }
    val afm = ctx.getSystemService(AutofillManager::class.java)
    val enabled = remember(nonce) { runCatching { afm?.hasEnabledAutofillServices() == true }.getOrDefault(false) }
    val linked = remember(nonce) { links.links() }
    val blocked = remember(nonce) { links.blocked() }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) nonce++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Page("Autofill in other apps", { c.nav.back() }, subtitle = if (enabled) "On" else "Off") {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Card {
                    Row2(if (enabled) "Gecko Browser is your autofill service" else "Turn on autofill", if (enabled) "Change in Android settings" else "Choose Gecko Browser in the Android list",
                        Icons.Rounded.Password, onClick = {
                            val i = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).setData(Uri.parse("package:" + ctx.packageName))
                            runCatching { ctx.startActivity(i) }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                        })
                }
                Text("How it works: when another app or browser shows a login form, Android offers \"Gecko Browser\". Tapping it always asks for your fingerprint or master password first. " +
                    "Other browsers get only the logins for the website they are showing. Apps get nothing until you link them to a login yourself, the first time you use them.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
            item { SectionTitle("Linked apps") }
            if (linked.isEmpty()) item { Text("No apps linked yet.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp)) }
            else item {
                Card {
                    linked.entries.forEachIndexed { i, (pkg, domain) ->
                        if (i > 0) Divider()
                        Row2(links.label(pkg), "Uses the login for $domain", Icons.Rounded.Apps, trailing = {
                            TextButton(onClick = { links.unlink(pkg); nonce++ }) { Text("Unlink") }
                        })
                    }
                }
            }
            if (blocked.isNotEmpty()) {
                item { SectionTitle("Never offered in") }
                item {
                    Card {
                        blocked.forEachIndexed { i, pkg ->
                            if (i > 0) Divider()
                            Row2(links.label(pkg), null, Icons.Rounded.Block, trailing = { TextButton(onClick = { links.unblock(pkg); nonce++ }) { Text("Allow") } })
                        }
                    }
                }
            }
        }
    }
}
