package app.geckobrowser.engine

import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.WebExtension

/** Things the engine needs the person to decide or see. The UI shows each one and completes it. */
sealed class BrowserRequest {
    open val tabId: String? = null

    class Prompt(override val tabId: String, val prompt: PromptDelegate.BasePrompt, val result: GeckoResult<PromptDelegate.PromptResponse>, val host: String) : BrowserRequest()
    class SitePermission(override val tabId: String, val permission: PermissionDelegate.ContentPermission, val result: GeckoResult<Int>, val host: String) : BrowserRequest()
    class Media(
        override val tabId: String, val host: String,
        val video: Array<PermissionDelegate.MediaSource>?, val audio: Array<PermissionDelegate.MediaSource>?,
        val callback: PermissionDelegate.MediaCallback,
    ) : BrowserRequest()
    class AndroidPermissions(override val tabId: String, val permissions: Array<String>, val callback: PermissionDelegate.Callback) : BrowserRequest()
    class ContextMenu(override val tabId: String, val element: GeckoSession.ContentDelegate.ContextElement) : BrowserRequest()
    class ExternalApp(override val tabId: String, val uri: String) : BrowserRequest()
    class Malware(override val tabId: String, val url: String, val result: GeckoResult<AllowOrDeny>) : BrowserRequest()
    class Toast(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null) : BrowserRequest()
    class ExtensionInstall(
        val extension: WebExtension, val permissions: Array<String>, val origins: Array<String>,
        val result: GeckoResult<WebExtension.PermissionPromptResponse>,
    ) : BrowserRequest()
    class ExtensionPopup(val extension: WebExtension, val session: GeckoSession) : BrowserRequest()
    class DangerousDownload(val fileName: String, val proceed: () -> Unit) : BrowserRequest()
    /** Pre-install compatibility report for an extension package. */
    class ExtensionCheck(val name: String, val report: app.geckobrowser.core.ExtensionCompat.Report, val install: (() -> Unit)?) : BrowserRequest()
    /** A userscript wants to download extra code or files; ask before fetching anything. */
    class ScriptRemoteFiles(val name: String, val urls: List<String>, val confirm: () -> Unit) : BrowserRequest()
    /** A page with typed-in text is about to be put to sleep, archived or closed. */
    class UnsavedForm(override val tabId: String, val action: String, val proceed: () -> Unit) : BrowserRequest()
    class SaveAs(val fileName: String, val mime: String, val onUri: (android.net.Uri?) -> Unit) : BrowserRequest()
}
