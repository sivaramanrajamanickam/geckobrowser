package app.geckobrowser.ui

import app.geckobrowser.core.ExtensionCompat.Level as CompatLevel

import android.content.Intent
import android.webkit.URLUtil
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import app.geckobrowser.engine.BrowserRequest
import app.geckobrowser.engine.Vault
import app.geckobrowser.graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension

/** Shows the oldest pending engine request as a dialog or sheet. */
@Composable
fun RequestHost(c: AppController) {
    val g = LocalContext.current.graph
    val vaultState by g.vault.state.collectAsState()
    // A login the person chose to save while the vault was locked is saved as soon as it is unlocked.
    LaunchedEffect(vaultState) {
        if (vaultState == Vault.State.UNLOCKED) c.pendingLogin?.let { l -> c.pendingLogin = null; g.vault.autocomplete.onLoginSave(l); g.toast("Password saved") }
    }
    val r = c.pending.firstOrNull() ?: return
    val done: () -> Unit = { c.pending.remove(r) }
    when (r) {
        is BrowserRequest.Prompt -> PromptDialog(r, done)
        is BrowserRequest.SitePermission -> {
            val what = when (r.permission.permission) {
                PermissionDelegate.PERMISSION_GEOLOCATION -> "know your location"
                PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> "send you notifications"
                PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> "store data permanently"
                PermissionDelegate.PERMISSION_XR -> "use virtual reality devices"
                PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> "play protected (DRM) media"
                PermissionDelegate.PERMISSION_STORAGE_ACCESS -> "use its cookies while embedded in another site"
                PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE, PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> "play media automatically"
                PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS -> "access devices on your phone"
                PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS -> "access your local network"
                else -> "use a browser feature"
            }
            PermissionAsk("${r.host} wants to $what", null,
                onAllow = { r.result.complete(PermissionDelegate.ContentPermission.VALUE_ALLOW); done() },
                onDeny = { r.result.complete(PermissionDelegate.ContentPermission.VALUE_DENY); done() })
        }
        is BrowserRequest.Media -> {
            val parts = listOfNotNull(if (!r.video.isNullOrEmpty()) "camera" else null, if (!r.audio.isNullOrEmpty()) "microphone" else null)
            PermissionAsk("${r.host} wants to use your ${parts.joinToString(" and ")}", "You can change this later in Site permissions.",
                onAllow = { r.callback.grant(r.video?.firstOrNull(), r.audio?.firstOrNull()); done() },
                onDeny = { r.callback.reject(); done() })
        }
        is BrowserRequest.AndroidPermissions -> LaunchedEffect(r) {
            c.activity.permissionCallback = { res -> if (res.values.all { it }) r.callback.grant() else r.callback.reject() }
            c.activity.runtimePermissions.launch(r.permissions)
            done()
        }
        is BrowserRequest.ContextMenu -> ContextMenuSheet(c, r, done)
        is BrowserRequest.ExternalApp -> ConfirmDialog("Open in another app?", "This page wants to open ${r.uri.substringBefore(':')}: links in an app on your phone.", "Open", danger = false, onDismiss = done) {
            runCatching { c.activity.startActivity(Intent.parseUri(r.uri, Intent.URI_INTENT_SCHEME).apply { addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null }) }
                .onFailure { g.toast("No app can open this link") }
        }
        is BrowserRequest.Malware -> AlertDialog(onDismissRequest = { }, icon = { Icon(Icons.Rounded.Warning, null, tint = StateColors.danger) },
            title = { Text("Dangerous site blocked") },
            text = { Text("${app.geckobrowser.core.UrlTools.host(r.url)} is listed as harmful (phishing or malware). Visiting it may put your accounts or phone at risk.") },
            confirmButton = { TextButton(onClick = { r.result.complete(AllowOrDeny.DENY); done(); g.tabs.selected?.session?.goBack() }) { Text("Go back to safety") } },
            dismissButton = { TextButton(onClick = { r.result.complete(AllowOrDeny.ALLOW); done() }) { Text("Visit anyway", color = StateColors.danger) } })
        is BrowserRequest.ExtensionInstall -> ExtensionInstallDialog(r, done)
        is BrowserRequest.ExtensionPopup -> ExtensionPopupDialog(r, done)
        is BrowserRequest.DangerousDownload -> ConfirmDialog("Download ${r.fileName}?", "Files like this can install apps or run code on your phone. Only continue if you trust where it came from.", "Download anyway", onDismiss = done) { r.proceed() }
        is BrowserRequest.SaveAs -> SaveAsLauncher(r, done)
        is BrowserRequest.Toast -> LaunchedEffect(r) { done() }
        is BrowserRequest.ExtensionCheck -> ExtensionCheckDialog(r, done)
        is BrowserRequest.ScriptRemoteFiles -> AlertDialog(onDismissRequest = done,
            icon = { Icon(Icons.Rounded.Warning, null, tint = StateColors.warning) },
            title = { Text("${r.name} downloads extra files") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text("This script loads code or files from these addresses. They are downloaded once, checked, stored on this phone and run together with the script. Only continue if you trust them.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                    r.urls.forEach { u -> Text("• " + u.substringBefore('#'), style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) }
                }
            },
            confirmButton = { TextButton(onClick = { done(); r.confirm() }) { Text("Download and install") } },
            dismissButton = { TextButton(onClick = done) { Text("Cancel") } })
        is BrowserRequest.UnsavedForm -> ConfirmDialog("You typed something on this page", "If you ${r.action}, what you typed may be lost.", "Continue", onDismiss = done) { r.proceed() }
    }
}

@Composable
private fun ExtensionCheckDialog(r: BrowserRequest.ExtensionCheck, done: () -> Unit) {
    AlertDialog(onDismissRequest = done,
        title = { Text(r.name) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(r.report.summary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                r.report.items.forEach { i ->
                    val (label, color) = when (i.level) {
                        CompatLevel.SUPPORTED -> "Works" to StateColors.live; CompatLevel.PARTIAL -> "Partly" to StateColors.warning
                        CompatLevel.UNSUPPORTED -> "Doesn't work" to StateColors.danger; CompatLevel.UNKNOWN -> "Unknown" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(label, color = color, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(84.dp))
                        Column(Modifier.weight(1f)) {
                            Text(i.name, style = MaterialTheme.typography.bodySmall)
                            if (i.note != "Supported") Text(i.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { if (r.install != null) TextButton(onClick = { done(); r.install.invoke() }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = done) { Text(if (r.install != null) "Cancel" else "Close") } })
}

@Composable
private fun PermissionAsk(title: String, text: String?, onAllow: () -> Unit, onDeny: () -> Unit) {
    AlertDialog(onDismissRequest = onDeny, title = { Text(title) }, text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow") } }, dismissButton = { TextButton(onClick = onDeny) { Text("Block") } })
}

@Composable
private fun SaveAsLauncher(r: BrowserRequest.SaveAs, done: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(r.mime)) { uri -> r.onUri(uri); done() }
    LaunchedEffect(r) { launcher.launch(r.fileName) }
}

@Composable
private fun PromptDialog(r: BrowserRequest.Prompt, done: () -> Unit) {
    val g = LocalContext.current.graph
    val c = LocalController.current
    val p = r.prompt
    fun finish(resp: PromptResponse) { r.result.complete(resp); done() }
    val dismiss = { finish(p.dismiss()) }
    val title = p.title?.takeIf { it.isNotBlank() } ?: r.host
    when (p) {
        is PromptDelegate.AlertPrompt -> AlertDialog(dismiss, title = { Text(title) }, text = { Text(p.message ?: "") }, confirmButton = { TextButton(onClick = dismiss) { Text("OK") } })
        is PromptDelegate.ButtonPrompt -> AlertDialog(dismiss, title = { Text(title) }, text = { Text(p.message ?: "") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { finish(p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }) { Text("Cancel") } })
        is PromptDelegate.TextPrompt -> { var v by remember { mutableStateOf(p.defaultValue ?: "") }
            AlertDialog(dismiss, title = { Text(title) }, text = { Column { Text(p.message ?: ""); OutlinedTextField(v, { v = it }, singleLine = true) } },
                confirmButton = { TextButton(onClick = { finish(p.confirm(v)) }) { Text("OK") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }) }
        is PromptDelegate.AuthPrompt -> {
            val onlyPw = p.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
            var u by remember { mutableStateOf(p.authOptions.username ?: "") }; var pw by remember { mutableStateOf(p.authOptions.password ?: "") }
            AlertDialog(dismiss, title = { Text("Sign in to ${r.host}") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                p.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!onlyPw) OutlinedTextField(u, { u = it }, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            } }, confirmButton = { TextButton(onClick = { finish(if (onlyPw) p.confirm(pw) else p.confirm(u, pw)) }) { Text("Sign in") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
        }
        is PromptDelegate.ChoicePrompt -> {
            val flat = remember(p) { p.choices.flatMap { ch -> if (ch.items != null) ch.items!!.toList() else listOf(ch) }.filter { !it.separator } }
            val selected = remember(p) { mutableStateListOf<String>().apply { addAll(flat.filter { it.selected }.map { it.id }) } }
            val multiple = p.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
            AlertDialog(dismiss, title = { Text(p.message ?: title) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    flat.forEach { ch ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !ch.disabled) {
                            if (multiple) { if (ch.id in selected) selected.remove(ch.id) else selected.add(ch.id) } else finish(p.confirm(ch))
                        }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (multiple) Checkbox(ch.id in selected, null) else RadioButton(ch.selected, null)
                            Spacer(Modifier.width(8.dp)); Text(ch.label, color = if (ch.disabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }, confirmButton = { if (multiple) TextButton(onClick = { finish(p.confirm(selected.toTypedArray())) }) { Text("OK") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
        }
        is PromptDelegate.ColorPrompt -> {
            val palette = listOf("#000000", "#FFFFFF", "#E5484D", "#E17055", "#FDCB6E", "#00B894", "#0984E3", "#6C5CE7", "#E84393", "#636E72") + (p.predefinedValues?.toList() ?: emptyList())
            var v by remember { mutableStateOf(p.defaultValue ?: "#000000") }
            AlertDialog(dismiss, title = { Text("Pick a colour") }, text = { Column {
                palette.distinct().chunked(5).forEach { row -> Row { row.forEach { hex ->
                    val col = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
                    Box(Modifier.padding(4.dp).size(36.dp).clip(CircleShape).background(col).clickable { v = hex })
                } } }
                OutlinedTextField(v, { v = it }, singleLine = true, label = { Text("Hex") })
            } }, confirmButton = { TextButton(onClick = { finish(p.confirm(v)) }) { Text("OK") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
        }
        is PromptDelegate.DateTimePrompt -> DateTimeDialog(p, title, { finish(it) }, dismiss)
        is PromptDelegate.FilePrompt -> FilePromptLauncher(p, { finish(it) }, dismiss)
        is PromptDelegate.PopupPrompt -> AlertDialog(dismiss, title = { Text("Pop-up blocked") }, text = { Text("${r.host} wants to open ${p.targetUri ?: "a new window"}.") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.ALLOW)) }) { Text("Allow") } }, dismissButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.DENY)) }) { Text("Block") } })
        is PromptDelegate.RepostConfirmPrompt -> AlertDialog(dismiss, title = { Text("Send the form again?") }, text = { Text("Reloading will resend the data you entered (it may repeat a purchase or post).") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.ALLOW)) }) { Text("Resend") } }, dismissButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.DENY)) }) { Text("Cancel") } })
        is PromptDelegate.BeforeUnloadPrompt -> AlertDialog(dismiss, title = { Text("Leave this page?") }, text = { Text("Changes you made may not be saved.") },
            confirmButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.ALLOW)) }) { Text("Leave") } }, dismissButton = { TextButton(onClick = { finish(p.confirm(AllowOrDeny.DENY)) }) { Text("Stay") } })
        is PromptDelegate.SharePrompt -> LaunchedEffect(p) {
            val text = listOfNotNull(p.text, p.uri).joinToString("\n")
            runCatching { c.activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, p.title), "Share")) }
                .onSuccess { finish(p.confirm(PromptDelegate.SharePrompt.Result.SUCCESS)) }.onFailure { finish(p.confirm(PromptDelegate.SharePrompt.Result.FAILURE)) }
        }
        is PromptDelegate.AutocompleteRequest<*> -> AutocompleteDialog(p, r.host, { finish(it) }, dismiss)
        else -> LaunchedEffect(p) { dismiss() }
    }
}

@Composable
private fun AutocompleteDialog(p: PromptDelegate.AutocompleteRequest<*>, host: String, finish: (PromptResponse) -> Unit, dismiss: () -> Unit) {
    val g = LocalContext.current.graph
    val c = LocalController.current
    val prefs by g.settings.prefs.collectAsState()
    val first = p.options.firstOrNull()
    when (first) {
        is Autocomplete.LoginSaveOption -> {
            if (!prefs.offerToSavePasswords) { LaunchedEffect(p) { dismiss() }; return }
            val locked = g.vault.state.value != Vault.State.UNLOCKED
            AlertDialog(dismiss, title = { Text("Save password for $host?") }, text = { Text("Username: ${first.value.username.ifBlank { "(none)" }}\nIt's stored encrypted in your password vault." + if (locked) "\nYou'll unlock the vault first." else "") },
                confirmButton = { TextButton(onClick = {
                    if (locked) { c.pendingLogin = first.value; dismiss(); c.nav.go(Screen.Vault) } else finish(p.confirm(first))
                }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Not now") } })
        }
        is Autocomplete.LoginSelectOption -> AlertDialog(dismiss, title = { Text("Sign in to $host") }, text = {
            Column { p.options.forEach { o -> val login = (o as Autocomplete.LoginSelectOption).value
                Row2(login.username.ifBlank { "(no username)" }, "Saved password", onClick = { finish(p.confirm(o)) })
            } }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
        else -> LaunchedEffect(p) { dismiss() }
    }
}

@Composable
private fun DateTimeDialog(p: PromptDelegate.DateTimePrompt, title: String, finish: (PromptResponse) -> Unit, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(p) {
        val cal = java.util.Calendar.getInstance()
        val def = p.defaultValue
        fun pad(n: Int) = n.toString().padStart(2, '0')
        when (p.type) {
            PromptDelegate.DateTimePrompt.Type.TIME -> {
                val (h, m) = def?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size >= 2 }?.let { it[0] to it[1] } ?: (cal.get(java.util.Calendar.HOUR_OF_DAY) to cal.get(java.util.Calendar.MINUTE))
                android.app.TimePickerDialog(ctx, { _, hh, mm -> finish(p.confirm("${pad(hh)}:${pad(mm)}")) }, h, m, true).apply { setOnCancelListener { dismiss() } }.show()
            }
            else -> {
                val parts = def?.substringBefore('T')?.split("-")?.mapNotNull { it.toIntOrNull() }
                val y = parts?.getOrNull(0) ?: cal.get(java.util.Calendar.YEAR); val mo = (parts?.getOrNull(1) ?: (cal.get(java.util.Calendar.MONTH) + 1)) - 1; val d = parts?.getOrNull(2) ?: cal.get(java.util.Calendar.DAY_OF_MONTH)
                android.app.DatePickerDialog(ctx, { _, yy, mm, dd ->
                    val date = "$yy-${pad(mm + 1)}-${pad(dd)}"
                    when (p.type) {
                        PromptDelegate.DateTimePrompt.Type.MONTH -> finish(p.confirm("$yy-${pad(mm + 1)}"))
                        PromptDelegate.DateTimePrompt.Type.WEEK -> { val c2 = java.util.Calendar.getInstance().apply { set(yy, mm, dd) }; finish(p.confirm("$yy-W${pad(c2.get(java.util.Calendar.WEEK_OF_YEAR))}")) }
                        PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> android.app.TimePickerDialog(ctx, { _, hh, mi -> finish(p.confirm("${date}T${pad(hh)}:${pad(mi)}")) }, 12, 0, true).apply { setOnCancelListener { dismiss() } }.show()
                        else -> finish(p.confirm(date))
                    }
                }, y, mo, d).apply { setOnCancelListener { dismiss() } }.show()
            }
        }
    }
}

@Composable
private fun FilePromptLauncher(p: PromptDelegate.FilePrompt, finish: (PromptResponse) -> Unit, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val multiple = p.type == PromptDelegate.FilePrompt.Type.MULTIPLE
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri == null) dismiss() else finish(p.confirm(ctx, uri)) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isEmpty()) dismiss() else finish(p.confirm(ctx, uris.toTypedArray())) }
    LaunchedEffect(p) {
        val types = p.mimeTypes?.filter { it.contains('/') }?.takeIf { it.isNotEmpty() }?.toTypedArray() ?: arrayOf("*/*")
        if (multiple) many.launch(types) else one.launch(types)
    }
}

@Composable
private fun ContextMenuSheet(c: AppController, r: BrowserRequest.ContextMenu, done: () -> Unit) {
    val g = LocalContext.current.graph
    val e = r.element
    val tab = g.tabs.tab(r.tabId)
    val private = tab?.private == true
    val link = e.linkUri
    val src = e.srcUri
    fun act(f: () -> Unit): () -> Unit = { done(); f() }
    fun download(url: String) = g.downloads.begin(url, URLUtil.guessFileName(url, null, null), null, -1, null, r.tabId, private, tab?.entity?.url)
    Sheet(done) {
        Text(link ?: src ?: e.title ?: "", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        Card {
            if (link != null) {
                Row2("Open in new tab", null, Icons.Rounded.Tab, onClick = act { g.tabs.newTab(link, private = private, parentId = r.tabId) })
                Row2("Open in background", null, Icons.Rounded.Tab, onClick = act { g.tabs.newTab(link, private = private, background = true, parentId = r.tabId); g.toast("Opened in background") })
                if (!private) Row2("Open in private tab", null, Icons.Rounded.VisibilityOff, onClick = act { g.tabs.newTab(link, private = true) })
                if (!private) Row2("Save for later (archive)", "Keeps it without loading it", Icons.Rounded.Inventory2, onClick = act {
                    val t = g.tabs.newTab(link, background = true); g.scope.launch { delay(300); g.tabs.archiveTab(t, "later") }
                })
                Row2("Copy link", null, Icons.Rounded.ContentCopy, onClick = act { c.copy("Link", link); g.toast("Link copied") })
                Row2("Share link", null, Icons.Rounded.Share, onClick = act { c.share(link, e.linkText ?: link) })
                Row2("Download link", null, Icons.Rounded.Download, onClick = act { download(link) })
            }
            if (src != null) {
                val kind = when (e.type) { 1 -> "image"; 2 -> "video"; 3 -> "audio"; else -> "media" }
                Row2("Open $kind in new tab", null, Icons.Rounded.Image, onClick = act { g.tabs.newTab(src, private = private, parentId = r.tabId) })
                Row2("Download $kind", null, Icons.Rounded.Download, onClick = act { download(src) })
                Row2("Copy $kind address", null, Icons.Rounded.ContentCopy, onClick = act { c.copy("Address", src); g.toast("Copied") })
            }
            if (link == null && src == null) Row2("Nothing to do here", null, onClick = done)
        }
    }
}

@Composable
private fun ExtensionInstallDialog(r: BrowserRequest.ExtensionInstall, done: () -> Unit) {
    var privateOk by remember { mutableStateOf(false) }
    val m = r.extension.metaData
    val labels = mapOf(
        "tabs" to "See your open tabs", "<all_urls>" to "Read and change data on all websites", "webRequest" to "Watch network traffic", "webRequestBlocking" to "Block network requests",
        "storage" to "Store data", "cookies" to "Read and change cookies", "downloads" to "Download files", "notifications" to "Show notifications", "clipboardWrite" to "Write to the clipboard",
        "clipboardRead" to "Read the clipboard", "history" to "Read history", "bookmarks" to "Read and change bookmarks", "geolocation" to "Know your location", "privacy" to "Change privacy settings",
    )
    fun answer(ok: Boolean) { r.result.complete(WebExtension.PermissionPromptResponse(ok, ok && privateOk, false)); done() }
    AlertDialog({ answer(false) }, title = { Text("Add ${m.name ?: "extension"}?") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("It will be able to:", style = MaterialTheme.typography.titleSmall)
            (r.permissions.map { labels[it] ?: it } + r.origins.map { if (it == "<all_urls>" || it == "*://*/*") labels["<all_urls>"]!! else "Access $it" }).distinct().forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            if (r.permissions.isEmpty() && r.origins.isEmpty()) Text("No special permissions.")
            Spacer(Modifier.height(8.dp))
            Row(Modifier.clickable { privateOk = !privateOk }, verticalAlignment = Alignment.CenterVertically) { Checkbox(privateOk, { privateOk = it }); Text("Allow in private tabs") }
        }
    }, confirmButton = { TextButton(onClick = { answer(true) }) { Text("Add") } }, dismissButton = { TextButton(onClick = { answer(false) }) { Text("Cancel") } })
}

@Composable
private fun ExtensionPopupDialog(r: BrowserRequest.ExtensionPopup, done: () -> Unit) {
    var ready by remember { mutableStateOf(r.session.isOpen) }
    LaunchedEffect(r) { repeat(40) { if (r.session.isOpen) { ready = true; return@LaunchedEffect }; delay(50) } }
    Dialog(onDismissRequest = { r.session.close(); done() }) {
        Column(Modifier.fillMaxWidth().height(480.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
            Text(r.extension.metaData.name ?: "Extension", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(14.dp))
            if (ready) AndroidView({ ctx -> GeckoView(ctx).apply { setSession(r.session) } }, Modifier.fillMaxWidth().weight(1f), onRelease = { it.releaseSession() })
            else Text("Loading…", modifier = Modifier.padding(14.dp))
        }
    }
}
