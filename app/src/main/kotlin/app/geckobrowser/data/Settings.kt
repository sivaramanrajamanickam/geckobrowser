package app.geckobrowser.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.geckobrowser.core.CompressionProfile
import app.geckobrowser.core.LifecycleSettings
import app.geckobrowser.core.PerformanceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Every user setting, stored as one JSON document so new settings get defaults automatically. */
@Serializable
data class Prefs(
    // General
    val homepage: String = "home",
    val searchEngineId: String = "duckduckgo",
    val searchSuggestions: Boolean = true,
    val startup: String = "restore", // restore | home | last
    val theme: String = "system", // light | dark | system
    val accent: Long = 0xFF6C5CE7,
    val layout: String = "standard", // compact | standard
    val toolbarBottom: Boolean = true,
    val reduceMotion: Boolean = false,
    val highContrast: Boolean = false,
    val fontScale: Float = 1f,
    val quickActions: List<String> = listOf("tabs", "bookmarks", "history", "downloads", "archive", "settings"),
    val onboarded: Boolean = false,

    // Tabs
    val profile: String = PerformanceProfile.BALANCED.name,
    val autoSuspend: Boolean = true,
    val autoArchive: Boolean = true,
    val eligibleAfterMin: Int = 10,
    val suspendAfterMin: Int = 60,
    val archiveAfterMin: Int = 24 * 60,
    val deepStorageDays: Int = 7,
    val maxLiveTabs: Int = 3,
    val autoGroupByDomain: Boolean = false,
    val snapshotMode: String = "visual", // none | visual | offline | both | reader (what to keep when a tab is put to sleep)
    val batteryAware: Boolean = true, // sleep tabs sooner when the battery is low or Battery Saver is on
    val warnUnsavedForms: Boolean = true,
    val closeDuplicatePrompt: Boolean = true,
    val workspaceId: String = "personal",

    // Storage
    val compression: String = CompressionProfile.BALANCED.name,
    val thumbQuotaMb: Int = 150,
    val snapshotQuotaMb: Int = 500,
    val archiveQuotaMb: Int = 800,
    val cacheQuotaMb: Int = 250,
    val autoCleanup: Boolean = true,

    // Privacy
    val adBlock: Boolean = true,
    val trackerBlock: Boolean = true,
    val blockMalware: Boolean = true,
    val blockSocial: Boolean = false,
    val blockAnnoyances: Boolean = false,
    val geckoTrackingProtection: String = "strict", // off | standard | strict
    val cookiePolicy: String = "isolate", // all | isolate | nothirdparty | none
    val httpsOnly: Boolean = true,
    val globalPrivacyControl: Boolean = true,
    val stripTrackingParams: Boolean = true,
    val historyRetentionDays: Int = 90,
    val saveHistory: Boolean = true,
    val clearOnExit: Boolean = false,
    val safeBrowsing: Boolean = true,
    val javascript: Boolean = true,
    val dataSaver: Boolean = false,
    val loadImages: Boolean = true,
    val preload: String = "wifi", // never | wifi | always
    val dohMode: String = "off", // off | first (fallback to normal DNS) | only (never fall back)
    val dohUri: String = "https://mozilla.cloudflare-dns.com/dns-query",
    val fingerprintProtection: Boolean = false, // full protection everywhere (baseline protection is always on)
    val fingerprintProtectionPrivate: Boolean = true,

    // Developer
    val developerMode: Boolean = false,
    val remoteDebugging: Boolean = false,
    val consoleCapture: Boolean = true,
    val userScriptsEnabled: Boolean = true,
    val userScriptsInPrivate: Boolean = false,

    // Desktop mode
    val desktopDefault: Boolean = false,
    val desktopUserAgent: String = "",
    val desktopZoom: Float = 1f,
    val navigatorEnabled: Boolean = true,
    val navigatorSize: Float = 1f,
    val navigatorX: Float = -1f,
    val navigatorY: Float = 0.35f,
    val mouseSpeed: Float = 1.2f,
    val navigatorOpacity: Float = 0.92f,
    val touchFriendlyNavigator: Boolean = false, // bigger buttons, no virtual mouse
    val shortcuts: Map<String, String> = DEFAULT_SHORTCUTS,

    // Reader
    val readerFontSize: Float = 18f,
    val readerLineHeight: Float = 1.6f,
    val readerTheme: String = "paper", // paper | sepia | night
    val readerSerif: Boolean = true,

    // Security
    val vaultAutoLockMin: Int = 5,
    val vaultBiometrics: Boolean = true,
    val vaultClipboardClearSec: Int = 45,
    val offerToSavePasswords: Boolean = true,

    // Downloads
    val askDownloadLocation: Boolean = false,
    val warnDangerousDownloads: Boolean = true,
    val downloadNetwork: String = "any", // any (Wi-Fi and mobile data) | wifi (Wi-Fi only)
    val autoRetryDownloads: Boolean = true,
) {
    fun lifecycle(protectedGroups: Set<String>): LifecycleSettings = LifecycleSettings(
        autoSuspend = autoSuspend, autoArchive = autoArchive, eligibleAfterMin = eligibleAfterMin,
        suspendAfterMin = suspendAfterMin, archiveAfterMin = archiveAfterMin, deepStorageAfterDays = deepStorageDays,
        maxLiveTabs = maxLiveTabs, protectedGroupIds = protectedGroups,
    )

    fun compressionProfile(): CompressionProfile = runCatching { CompressionProfile.valueOf(compression) }.getOrDefault(CompressionProfile.BALANCED)

    fun withProfile(p: PerformanceProfile) = copy(
        profile = p.name, suspendAfterMin = p.suspendAfterMin, archiveAfterMin = p.archiveAfterMin, maxLiveTabs = p.maxLiveTabs,
        compression = when (p) { PerformanceProfile.POWER_SAVER -> CompressionProfile.MAXIMUM.name; PerformanceProfile.BALANCED -> CompressionProfile.BALANCED.name; PerformanceProfile.PERFORMANCE -> CompressionProfile.HIGH.name },
        preload = when (p) { PerformanceProfile.POWER_SAVER -> "never"; PerformanceProfile.BALANCED -> "wifi"; PerformanceProfile.PERFORMANCE -> "always" },
    )

    companion object {
        val DEFAULT_SHORTCUTS = mapOf(
            "ctrl+l" to "focus_address", "ctrl+t" to "new_tab", "ctrl+w" to "close_tab", "ctrl+r" to "reload",
            "f5" to "reload", "alt+left" to "back", "alt+right" to "forward", "ctrl+tab" to "next_tab",
            "ctrl+shift+tab" to "previous_tab", "ctrl+d" to "bookmark", "ctrl+f" to "find", "ctrl+plus" to "zoom_in",
            "ctrl+minus" to "zoom_out", "ctrl+0" to "zoom_reset", "ctrl+shift+t" to "reopen_closed", "ctrl+h" to "history",
            "ctrl+j" to "downloads", "f11" to "fullscreen", "ctrl+shift+n" to "private_tab", "escape" to "stop",
        )
        val SHORTCUT_ACTIONS = listOf(
            "focus_address", "new_tab", "close_tab", "reload", "back", "forward", "next_tab", "previous_tab", "bookmark", "find",
            "zoom_in", "zoom_out", "zoom_reset", "reopen_closed", "history", "downloads", "fullscreen", "private_tab", "stop",
            "reader", "desktop_toggle", "navigator_toggle",
        )
    }
}

private val Context.store by preferencesDataStore("settings")

class SettingsStore(private val context: Context, scope: CoroutineScope) {
    private val key = stringPreferencesKey("prefs")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val prefs: StateFlow<Prefs> = context.store.data
        .map { p -> p[key]?.let { runCatching { json.decodeFromString(Prefs.serializer(), it) }.getOrNull() } ?: Prefs() }
        .stateIn(scope, SharingStarted.Eagerly, Prefs())

    val current: Prefs get() = prefs.value

    suspend fun update(f: (Prefs) -> Prefs) {
        context.store.edit { p ->
            val cur = p[key]?.let { runCatching { json.decodeFromString(Prefs.serializer(), it) }.getOrNull() } ?: Prefs()
            p[key] = json.encodeToString(Prefs.serializer(), f(cur))
        }
    }

    /** Load synchronously once at start-up (engine settings must be known before the runtime starts). */
    suspend fun load(): Prefs =
        context.store.data.first()[key]?.let { runCatching { json.decodeFromString(Prefs.serializer(), it) }.getOrNull() } ?: Prefs()

    suspend fun reset() { context.store.edit { it.clear() } }
}
