package app.geckobrowser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.geckobrowser.engine.HOME_URL
import app.geckobrowser.ui.AppController
import app.geckobrowser.ui.AppRoot
import app.geckobrowser.ui.Screen

/**
 * The single activity. The GeckoView lives inside the Compose tree for the whole life of the activity;
 * secondary screens are drawn on top of it so the page is never torn down while you browse settings.
 */
class MainActivity : FragmentActivity() {
    lateinit var controller: AppController
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var permissionCallback: ((Map<String, Boolean>) -> Unit)? = null
    val runtimePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        permissionCallback?.invoke(r); permissionCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        controller = AppController(this)
        setContent { AppRoot(controller) }
        handleIntent(intent, cold = savedInstanceState == null)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val sp = getSharedPreferences("ui", 0)
            if (!sp.getBoolean("askedNotif", false)) { sp.edit().putBoolean("askedNotif", true).apply(); notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent, cold = false)
    }

    private fun handleIntent(i: Intent?, cold: Boolean) {
        i ?: return
        val g = graph
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.let { url -> controller.nav.home(); g.tabs.newTab(url) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                val link = Regex("https?://\\S+").find(text)?.value
                controller.nav.home()
                if (link != null) g.tabs.newTab(link) else g.tabs.newTab(HOME_URL).also { g.tabs.load(it, text) }
            }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra("query")?.let { q -> controller.nav.home(); g.tabs.newTab(HOME_URL).also { g.tabs.load(it, q) } }
            "app.geckobrowser.NEW_TAB" -> { controller.nav.home(); g.tabs.newTab(HOME_URL); controller.chrome.editing = true }
            "app.geckobrowser.PRIVATE_TAB" -> { controller.nav.home(); g.tabs.newTab(HOME_URL, private = true) }
            "app.geckobrowser.ARCHIVE" -> controller.nav.go(Screen.Archive)
            "app.geckobrowser.DOWNLOADS" -> controller.nav.go(Screen.Downloads)
            else -> if (cold && g.settings.current.startup == "home") g.tabs.newTab(HOME_URL)
        }
    }

    /** Hardware keyboard shortcuts (desktop mode / DeX / Bluetooth keyboards). Configurable in settings. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && (event.isCtrlPressed || event.isAltPressed || event.keyCode in FN_KEYS)) {
            val combo = buildString {
                if (event.isCtrlPressed) append("ctrl+")
                if (event.isAltPressed) append("alt+")
                if (event.isShiftPressed) append("shift+")
                append(keyName(event.keyCode))
            }
            val action = graph.settings.current.shortcuts[combo]
            if (action != null && controller.perform(action)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        graph.vault.touch()
    }

    companion object {
        private val FN_KEYS = setOf(KeyEvent.KEYCODE_F5, KeyEvent.KEYCODE_F11, KeyEvent.KEYCODE_ESCAPE)
        fun keyName(code: Int): String = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_TAB -> "tab"; KeyEvent.KEYCODE_ESCAPE -> "escape"
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> "plus"
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> "minus"
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "f" + (code - KeyEvent.KEYCODE_F1 + 1)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> (code - KeyEvent.KEYCODE_0).toString()
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('a' + (code - KeyEvent.KEYCODE_A)).toString()
            else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").lowercase()
        }
    }
}
