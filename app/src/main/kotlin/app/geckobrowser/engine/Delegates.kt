package app.geckobrowser.engine

import android.util.Base64
import app.geckobrowser.core.UrlTools
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.WebRequestError

/** Site permission requests are turned into [BrowserRequest]s for the UI. */
class Permissions(private val tabs: TabManager) : PermissionDelegate {
    override fun onContentPermissionRequest(session: GeckoSession, perm: PermissionDelegate.ContentPermission): GeckoResult<Int>? {
        val t = tabs.tabFor(session) ?: return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
        // Autoplay of muted video is harmless; audible autoplay is blocked by default.
        when (perm.permission) {
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
            PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
        }
        val r = GeckoResult<Int>()
        tabs.emit(BrowserRequest.SitePermission(t.id, perm, r, UrlTools.host(perm.uri)))
        return r
    }

    override fun onMediaPermissionRequest(
        session: GeckoSession, uri: String, video: Array<PermissionDelegate.MediaSource>?,
        audio: Array<PermissionDelegate.MediaSource>?, callback: PermissionDelegate.MediaCallback,
    ) {
        val t = tabs.tabFor(session) ?: return callback.reject()
        tabs.emit(BrowserRequest.Media(t.id, UrlTools.host(uri), video, audio, callback))
    }

    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
        val t = tabs.tabFor(session) ?: return callback.reject()
        if (permissions.isNullOrEmpty()) return callback.grant()
        tabs.emit(BrowserRequest.AndroidPermissions(t.id, permissions, callback))
    }
}

/** JavaScript dialogs, file pickers, logins, pop-ups and so on. */
class Prompts(private val tabs: TabManager) : PromptDelegate {
    private fun ask(session: GeckoSession, p: PromptDelegate.BasePrompt): GeckoResult<PromptDelegate.PromptResponse> {
        val t = tabs.tabFor(session) ?: return GeckoResult.fromValue(p.dismiss())
        val r = GeckoResult<PromptDelegate.PromptResponse>()
        tabs.emit(BrowserRequest.Prompt(t.id, p, r, UrlTools.host(t.entity.url)))
        return r
    }

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = ask(session, prompt)
    override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = ask(session, prompt)
    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = ask(session, prompt)
    override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = ask(session, prompt)
    override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = ask(session, prompt)
    override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = ask(session, prompt)
    override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = ask(session, prompt)
    override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt) = ask(session, prompt)
    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt) = ask(session, prompt)
    override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = ask(session, prompt)
    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = ask(session, prompt)
    override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt) = ask(session, prompt)
    override fun onLoginSave(session: GeckoSession, request: PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.LoginSaveOption>) = ask(session, request)
    override fun onLoginSelect(session: GeckoSession, request: PromptDelegate.AutocompleteRequest<org.mozilla.geckoview.Autocomplete.LoginSelectOption>) = ask(session, request)
}

/** Friendly built-in error pages (data: URIs, no network needed). */
object ErrorPages {
    fun dataUri(uri: String, e: WebRequestError): String {
        val (title, body) = when (e.code) {
            WebRequestError.ERROR_UNKNOWN_HOST -> "Can't find this site" to "Check the address, or your internet connection."
            WebRequestError.ERROR_CONNECTION_REFUSED -> "The site refused to connect" to "It may be down or blocking connections."
            WebRequestError.ERROR_NET_TIMEOUT -> "The site took too long to answer" to "Try again in a moment."
            WebRequestError.ERROR_OFFLINE -> "You're offline" to "Connect to the internet and try again. Archived tabs with an offline copy still open from the Archive."
            WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_BAD_HSTS_CERT ->
                "This connection isn't secure" to "The site's security certificate could not be verified, so the page was not loaded. This protects you from impostor sites."
            WebRequestError.ERROR_HTTPS_ONLY -> "This site doesn't support a secure connection" to "HTTPS-only mode is on. You can turn it off in Settings › Privacy if you trust this site."
            WebRequestError.ERROR_MALFORMED_URI -> "That address doesn't look right" to "Check it for typos."
            WebRequestError.ERROR_UNSAFE_CONTENT_TYPE -> "Blocked unsafe content" to "This file type can't be shown safely."
            WebRequestError.ERROR_FILE_NOT_FOUND -> "File not found" to ""
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI, WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI,
            WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI, WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI ->
                "Dangerous site blocked" to "This site is known for malware or phishing."
            else -> "This page couldn't load" to "Something went wrong (code ${e.code})."
        }
        val safeUri = uri.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>$title</title>
<style>:root{color-scheme:light dark}body{font-family:system-ui,sans-serif;margin:0;display:flex;min-height:100vh;align-items:center;justify-content:center;background:Canvas;color:CanvasText}
.c{max-width:440px;padding:32px}.i{width:64px;height:64px;border-radius:20px;background:linear-gradient(135deg,#6C5CE7,#00B894);display:flex;align-items:center;justify-content:center;color:#fff;font-size:32px;margin-bottom:24px}
h1{font-size:22px;margin:0 0 12px}p{opacity:.75;line-height:1.5}code{font-size:12px;opacity:.6;word-break:break-all}
button{margin-top:20px;border:0;border-radius:14px;padding:14px 22px;font-size:16px;background:#6C5CE7;color:#fff}</style></head>
<body><div class="c"><div class="i">!</div><h1>$title</h1><p>$body</p><code>$safeUri</code><br><button onclick="location.reload()">Try again</button></div></body></html>"""
        return "data:text/html;base64," + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
    }
}
