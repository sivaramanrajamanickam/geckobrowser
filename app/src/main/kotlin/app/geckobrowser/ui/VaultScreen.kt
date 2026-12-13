package app.geckobrowser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geckobrowser.core.PasswordTools
import app.geckobrowser.engine.Vault
import app.geckobrowser.engine.VaultItem
import app.geckobrowser.graph
import kotlinx.coroutines.launch

@Composable
fun VaultScreen(c: AppController) {
    val g = LocalContext.current.graph
    val state by g.vault.state.collectAsState()
    when (state) {
        Vault.State.NOT_SET_UP -> VaultSetup(c)
        Vault.State.LOCKED -> VaultLocked(c)
        Vault.State.UNLOCKED -> VaultList(c)
    }
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide" else "Show") } })
}

@Composable
private fun StrengthBar(pw: String) {
    val s = PasswordTools.strength(pw)
    val color = when (s.score) { 0, 1 -> StateColors.danger; 2 -> StateColors.suspended; else -> StateColors.live }
    Column {
        LinearProgressIndicator(progress = { (s.score + 1) / 5f }, color = color, modifier = Modifier.fillMaxWidth())
        Text("${s.label} · about ${s.bits.toInt()} bits" + (s.hints.firstOrNull()?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VaultSetup(c: AppController) {
    val g = LocalContext.current.graph
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Page("Password vault", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Text("Create a master password", style = MaterialTheme.typography.headlineSmall)
            Text("Every saved login is encrypted with AES-256 using a key made from this password (Argon2id). It is never stored and can't be recovered, so choose one you will remember.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PasswordField(a, "Master password") { a = it }
            StrengthBar(a)
            PasswordField(b, "Repeat master password") { b = it }
            if (b.isNotEmpty() && a != b) Text("The passwords don't match", color = StateColors.danger, style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy && a.length >= 8 && a == b, onClick = { busy = true; g.scope.launch { g.vault.setup(a.toCharArray()); busy = false } }, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Creating…" else "Create vault")
            }
            Text("At least 8 characters. A short sentence is easy to remember and hard to guess.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun VaultLocked(c: AppController) {
    val g = LocalContext.current.graph
    val prefs by g.settings.prefs.collectAsState()
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var bio by remember { mutableStateOf(false) }
    var wipe by remember { mutableStateOf(false) }
    var recover by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { bio = prefs.vaultBiometrics && g.vault.biometricEnrolled() }
    fun tryBio() = g.scope.launch {
        val cipher = g.vault.unlockCipher() ?: run { error = "Fingerprint unlock needs to be set up again. Use your master password."; return@launch }
        c.biometric("Unlock passwords", cipher) { ok -> g.scope.launch { if (!g.vault.finishBiometricUnlock(ok)) error = "Fingerprint unlock failed. Use your master password." } }
    }
    LaunchedEffect(bio) { if (bio) tryBio() }
    Page("Password vault", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Text("Vault is locked", style = MaterialTheme.typography.headlineSmall)
            PasswordField(pw, "Master password") { pw = it; error = null }
            error?.let { Text(it, color = StateColors.danger, style = MaterialTheme.typography.bodySmall) }
            Button(enabled = pw.isNotEmpty() && !busy, onClick = {
                busy = true; g.scope.launch {
                    if (!g.vault.unlock(pw.toCharArray())) {
                        val wait = g.vault.lockoutRemainingMs(); val n = g.vault.failedAttempts()
                        error = if (wait > 0) "Too many wrong attempts. Try again in ${(wait + 999) / 1000} seconds. Your vault is safe and nothing was deleted."
                            else "Wrong master password" + (if (n >= 3) " ($n wrong attempts; after 5 the vault pauses for a while)" else "")
                    }
                    pw = ""; busy = false
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Unlocking…" else "Unlock") }
            if (bio) OutlinedButton(onClick = { tryBio() }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Use fingerprint") }
            var hasRecovery by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { hasRecovery = g.vault.hasRecoveryKey() }
            if (hasRecovery) TextButton(onClick = { recover = true }) { Text("Forgot it? Use your recovery key") }
            TextButton(onClick = { wipe = true }) { Text(if (hasRecovery) "Lost the recovery key too?" else "Forgot master password?") }
        }
    }
    if (recover) {
        var key by remember { mutableStateOf("") }; var n1 by remember { mutableStateOf("") }; var n2 by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
        AlertDialog({ recover = false }, title = { Text("Use recovery key") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Type the recovery key you wrote down when you created it, then choose a new master password.")
                OutlinedTextField(key, { key = it }, label = { Text("XXXX-XXXX-…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PasswordField(n1, "New master password") { n1 = it }; StrengthBar(n1); PasswordField(n2, "Repeat new password") { n2 = it }
                if (err.isNotEmpty()) Text(err, color = StateColors.danger)
            }
        }, confirmButton = { TextButton(enabled = key.length >= 32 && n1.length >= 8 && n1 == n2, onClick = {
            g.scope.launch {
                if (g.vault.recover(key, n1.toCharArray())) { recover = false; g.toast("Vault unlocked with your new master password") }
                else { val w = g.vault.lockoutRemainingMs(); err = if (w > 0) "Too many wrong attempts. Try again in ${(w + 999) / 1000} s." else "That recovery key doesn't match." }
            }
        }) { Text("Recover") } }, dismissButton = { TextButton(onClick = { recover = false }) { Text("Cancel") } })
    }
    if (wipe) ConfirmDialog("Start over?", "Without the master password or recovery key the saved logins can't be decrypted by anyone, including us: there is no back door. You can delete the vault and create a new one. Every saved login will be lost.", "Delete vault",
        onDismiss = { wipe = false }) { g.scope.launch { g.vault.wipe() } }
}

@Composable
private fun VaultList(c: AppController) {
    val g = LocalContext.current.graph
    val items by g.vault.items.collectAsState()
    val prefs by g.settings.prefs.collectAsState()
    var q by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<VaultItem?>(null) }
    var menu by remember { mutableStateOf(false) }
    var changeMaster by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf<String?>(null) }
    var bioEnrolled by remember { mutableStateOf(true) }
    var hasRecovery by remember { mutableStateOf(true) }
    var shownKey by remember { mutableStateOf<String?>(null) }
    var csvExport by remember { mutableStateOf(false) }
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { bioEnrolled = g.vault.biometricEnrolled(); hasRecovery = g.vault.hasRecoveryKey() }
    val dupes = remember(items) { g.vault.duplicates() }
    val reused = remember(items) { g.vault.reusedPasswords() }
    val ctx = LocalContext.current
    val saveDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingBackup; pendingBackup = null
        if (uri != null && text != null) runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }.onSuccess { g.toast("Encrypted backup saved") }.onFailure { g.toast("Couldn't save the backup") }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val text = pendingCsv; pendingCsv = null
        if (uri != null && text != null) runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
            .onSuccess { g.toast("CSV saved. Delete it once you've imported it elsewhere.") }.onFailure { g.toast("Couldn't save the file") }
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) g.scope.launch {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            if (text == null) g.toast("Couldn't read the file")
            else runCatching { g.vault.importCsv(text) }.onSuccess { n -> g.toast("Imported $n logins (duplicates skipped)") }.onFailure { g.toast(it.message ?: "Not a password CSV") }
        }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importText = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
        if (importText != null) backupMode = "import"
    }
    val shown = items.filter { q.isBlank() || it.title.contains(q, true) || it.origin.contains(q, true) || it.username.contains(q, true) }.sortedBy { (it.title.ifBlank { it.domain }).lowercase() }
    LaunchedEffect(q, edit) { g.vault.touch() }
    Page("Passwords", { c.nav.back() }, subtitle = "${items.size} saved · encrypted", actions = {
        IconButton(onClick = { g.vault.lock(); c.nav.back() }) { Icon(Icons.Rounded.LockOpen, "Lock now") }
        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            if (!bioEnrolled && prefs.vaultBiometrics) DropdownMenuItem({ Text("Unlock with fingerprint") }, { menu = false
                runCatching { g.vault.enrollCipher() }.onSuccess { cipher -> c.biometric("Turn on fingerprint unlock", cipher) { ok -> g.scope.launch { g.vault.finishEnroll(ok); bioEnrolled = true; g.toast("Fingerprint unlock is on") } } }
                    .onFailure { g.toast("This phone has no fingerprint set up") }
            })
            DropdownMenuItem({ Text("Change master password") }, { menu = false; changeMaster = true })
            DropdownMenuItem({ Text("Export encrypted backup") }, { menu = false; backupMode = "export" })
            DropdownMenuItem({ Text("Import backup") }, { menu = false; openDoc.launch(arrayOf("application/json", "text/plain", "*/*")) })
            DropdownMenuItem({ Text(if (hasRecovery) "New recovery key" else "Create recovery key") }, { menu = false; g.scope.launch { shownKey = g.vault.createRecoveryKey(); hasRecovery = true } })
            DropdownMenuItem({ Text("Import passwords (CSV)") }, { menu = false; openCsv.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) })
            DropdownMenuItem({ Text("Export passwords (CSV, not encrypted)") }, { menu = false; csvExport = true })
            DropdownMenuItem({ Text("Settings") }, { menu = false; c.nav.go(Screen.SettingsPage("security")) })
        }
    }) {
        SearchField(q, "Search passwords") { q = it }
        if (!hasRecovery) Card(padding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Create a recovery key", style = MaterialTheme.typography.titleSmall)
                    Text("If you ever forget your master password, this key opens the vault. Write it on paper; it is never uploaded.", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { g.scope.launch { shownKey = g.vault.createRecoveryKey(); hasRecovery = true } }) { Text("Create") }
            }
        }
        if (dupes.isNotEmpty()) Text("${dupes.size} logins are saved twice for the same site and username.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
        if (reused.isNotEmpty()) Card(padding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Warning, null, tint = StateColors.suspended); Spacer(Modifier.width(10.dp))
                Text("${reused.size} logins share a password. Changing them makes you safer.", style = MaterialTheme.typography.bodyMedium)
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 100.dp)) {
            if (shown.isEmpty()) item { EmptyState(Icons.Rounded.Key, if (items.isEmpty()) "No passwords yet" else "No matches", "Logins you save while browsing appear here. You can also add them yourself.") }
            items(shown, key = { it.id }) { it ->
                Row(Modifier.fillMaxWidth().clickable { edit = it }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (it.kind == "note") Icon(Icons.Rounded.StickyNote2, null, modifier = Modifier.size(36.dp)) else SiteLetter(it.domain, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.title.ifBlank { it.domain }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (it.kind == "note") "Secure note" else it.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (it.id in reused) Icon(Icons.Rounded.Warning, "Reused", tint = StateColors.suspended, modifier = Modifier.size(18.dp))
                    if (it.kind == "login") {
                        IconButton(onClick = { g.vault.copySecret("Username", it.username) }) { Icon(Icons.Rounded.Person, "Copy username") }
                        IconButton(onClick = { g.vault.copySecret("Password", it.password); g.toast("Password copied. It will be cleared in ${prefs.vaultClipboardClearSec} s") }) { Icon(Icons.Rounded.ContentCopy, "Copy password") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { edit = VaultItem() }, modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Add login") }
            OutlinedButton(onClick = { edit = VaultItem(kind = "note") }, modifier = Modifier.weight(1f)) { Text("Add note") }
        }
    }
    edit?.let { item -> VaultEditor(item, onDone = { edit = null }) }
    shownKey?.let { k ->
        AlertDialog({ }, title = { Text("Your recovery key") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Write this down and keep it somewhere safe, away from your phone. It is shown only now. Anyone who has it can open your vault. Any older recovery key no longer works.")
                Text(k, style = MaterialTheme.typography.titleMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
        }, confirmButton = { TextButton(onClick = { shownKey = null }) { Text("I wrote it down") } })
    }
    if (csvExport) {
        var typed by remember { mutableStateOf("") }
        AlertDialog({ csvExport = false }, icon = { Icon(Icons.Rounded.Warning, null, tint = StateColors.danger) }, title = { Text("Export without encryption?") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A CSV file contains every username and password in plain text. Any app or person who can open the file can read them. Use it only to move to another password manager, then delete it. For backups, use \"Export encrypted backup\" instead.")
                OutlinedTextField(typed, { typed = it }, label = { Text("Type EXPORT to continue") }, singleLine = true)
            }
        }, confirmButton = { TextButton(enabled = typed.trim() == "EXPORT", onClick = { csvExport = false; pendingCsv = g.vault.exportCsv(); saveCsv.launch("passwords.csv") }) { Text("Export", color = StateColors.danger) } },
            dismissButton = { TextButton(onClick = { csvExport = false }) { Text("Cancel") } })
    }
    if (changeMaster) {
        var old by remember { mutableStateOf("") }; var n1 by remember { mutableStateOf("") }; var n2 by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
        AlertDialog({ changeMaster = false }, title = { Text("Change master password") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(old, "Current password") { old = it }; PasswordField(n1, "New password") { n1 = it }; StrengthBar(n1); PasswordField(n2, "Repeat new password") { n2 = it }
                if (err.isNotEmpty()) Text(err, color = StateColors.danger)
            }
        }, confirmButton = { TextButton(enabled = n1.length >= 8 && n1 == n2, onClick = {
            g.scope.launch { if (g.vault.changeMaster(old.toCharArray(), n1.toCharArray())) { changeMaster = false; g.toast("Master password changed") } else err = "Current password is wrong" }
        }) { Text("Change") } }, dismissButton = { TextButton(onClick = { changeMaster = false }) { Text("Cancel") } })
    }
    backupMode?.let { mode ->
        var pw by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
        AlertDialog({ backupMode = null }, title = { Text(if (mode == "export") "Encrypted backup" else "Import backup") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (mode == "export") "Choose a password for the backup file. You'll need it to import it. The file is encrypted with AES-256-GCM." else "Enter the backup's password.")
                PasswordField(pw, "Backup password") { pw = it }
                if (err.isNotEmpty()) Text(err, color = StateColors.danger)
            }
        }, confirmButton = { TextButton(enabled = pw.length >= (if (mode == "export") 8 else 1), onClick = {
            g.scope.launch {
                if (mode == "export") { pendingBackup = g.vault.exportBackup(pw.toCharArray()); backupMode = null; saveDoc.launch("geckobrowser-passwords.json") }
                else runCatching { g.vault.importBackup(importText ?: "", pw.toCharArray()) }.onSuccess { n -> backupMode = null; importText = null; g.toast("Imported $n logins") }.onFailure { err = "Wrong password or not a backup file" }
            }
        }) { Text(if (mode == "export") "Export" else "Import") } }, dismissButton = { TextButton(onClick = { backupMode = null }) { Text("Cancel") } })
    }
}

@Composable
private fun VaultEditor(item: VaultItem, onDone: () -> Unit) {
    val g = LocalContext.current.graph
    var title by remember { mutableStateOf(item.title) }
    var origin by remember { mutableStateOf(item.origin) }
    var user by remember { mutableStateOf(item.username) }
    var pw by remember { mutableStateOf(item.password) }
    var notes by remember { mutableStateOf(item.notes) }
    var confirmDelete by remember { mutableStateOf(false) }
    val isNew = g.vault.items.value.none { it.id == item.id }
    AlertDialog(onDone, title = { Text(if (isNew) (if (item.kind == "note") "New note" else "New login") else title.ifBlank { item.domain }) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (item.kind == "login") {
                OutlinedTextField(origin, { origin = it }, label = { Text("Website (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(user, { user = it }, label = { Text("Username or email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PasswordField(pw, "Password") { pw = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { StrengthBar(pw) }
                    IconButton(onClick = { pw = PasswordTools.generate() }) { Icon(Icons.Rounded.Casino, "Generate strong password") }
                }
            }
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            if (!isNew) Text("Updated ${timeAgo(item.updatedAt)}", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = {
        onDone(); g.scope.launch { g.vault.save(item.copy(title = title.trim(), origin = origin.trim().let { if (it.isNotEmpty() && !it.contains("://")) "https://$it" else it }, username = user, password = pw, notes = notes, updatedAt = System.currentTimeMillis())) }
    }) { Text("Save") } }, dismissButton = { Row {
        if (!isNew) TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = StateColors.danger) }
        TextButton(onClick = onDone) { Text("Cancel") }
    } })
    if (confirmDelete) ConfirmDialog("Delete this login?", "It will be removed from the vault.", "Delete", onDismiss = { confirmDelete = false }) { onDone(); g.scope.launch { g.vault.delete(item.id) } }
}
