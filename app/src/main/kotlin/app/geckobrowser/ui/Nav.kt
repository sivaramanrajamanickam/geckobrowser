package app.geckobrowser.ui

import androidx.compose.runtime.mutableStateListOf

/** Screens shown on top of the always-present browser view. */
sealed class Screen {
    data object Tabs : Screen()
    data object Archive : Screen()
    data object Bookmarks : Screen()
    data object History : Screen()
    data object Downloads : Screen()
    data object Settings : Screen()
    data class SettingsPage(val page: String) : Screen()
    data object Vault : Screen()
    data object DevTools : Screen()
    data object Addons : Screen()
    data object Market : Screen()
    data object UserScripts : Screen()
    data class ScriptEditor(val id: String?) : Screen()
    data object Import : Screen()
    data object Export : Screen()
    data object Storage : Screen()
    data object Resources : Screen()
    data object NuclearClear : Screen()
    data object Reader : Screen()
    data object SitePermissions : Screen()
    data object Filters : Screen()
    data class OfflineCopy(val snapshotId: String) : Screen()
    data object SavedCopies : Screen()
    data object Autofill : Screen()
    data object Workspaces : Screen()
    data object RecentlyClosed : Screen()
    data object About : Screen()
}

class Navigator {
    val stack = mutableStateListOf<Screen>()
    val top: Screen? get() = stack.lastOrNull()
    fun go(s: Screen) { if (stack.lastOrNull() != s) stack.add(s) }
    fun back(): Boolean = if (stack.isEmpty()) false else { stack.removeAt(stack.size - 1); true }
    fun home() = stack.clear()
    fun replace(s: Screen) { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(s) }
}
