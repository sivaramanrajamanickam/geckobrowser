package app.geckobrowser.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import app.geckobrowser.R

/** Fields found on a screen that asked for autofill. */
internal class ParsedForm(val username: List<AutofillId>, val password: List<AutofillId>, val webDomain: String?, val usernameValue: String?, val passwordValue: String?)

internal fun parseStructure(structure: AssistStructure): ParsedForm {
    val users = ArrayList<AutofillId>(); val passes = ArrayList<AutofillId>()
    var web: String? = null; var userVal: String? = null; var passVal: String? = null
    val userWords = Regex("user|email|e-mail|login|account|phone|mobile|id\\b|identifier", RegexOption.IGNORE_CASE)
    val passWords = Regex("pass|pwd|pin\\b|secret", RegexOption.IGNORE_CASE)
    fun visit(n: AssistStructure.ViewNode) {
        if (web == null && !n.webDomain.isNullOrBlank()) web = n.webDomain
        val id = n.autofillId
        if (id != null && n.autofillType == View.AUTOFILL_TYPE_TEXT) {
            val hints = n.autofillHints.orEmpty().map { it.lowercase() }
            val variation = n.inputType and InputType.TYPE_MASK_VARIATION
            val htmlType = n.htmlInfo?.attributes?.firstOrNull { it.first == "type" }?.second?.lowercase()
            val htmlName = n.htmlInfo?.attributes?.filter { it.first == "name" || it.first == "id" || it.first == "autocomplete" }?.joinToString(" ") { it.second }.orEmpty()
            val text = listOfNotNull(n.idEntry, n.hint, htmlName, n.contentDescription?.toString()).joinToString(" ")
            val isPassword = hints.any { it.contains("password") } || htmlType == "password" ||
                (n.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
                (n.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER && (n.inputType and InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0 ||
                (hints.isEmpty() && passWords.containsMatchIn(text) && htmlType != "hidden")
            val isUser = !isPassword && (hints.any { it.contains("username") || it.contains("email") || it == View.AUTOFILL_HINT_PHONE.lowercase() } ||
                htmlType == "email" || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                (hints.isEmpty() && userWords.containsMatchIn(text) && htmlType != "hidden" && htmlType != "search"))
            if (isPassword) { passes += id; n.autofillValue?.takeIf { it.isText }?.textValue?.toString()?.takeIf { it.isNotEmpty() }?.let { passVal = it } }
            else if (isUser) { users += id; n.autofillValue?.takeIf { it.isText }?.textValue?.toString()?.takeIf { it.isNotEmpty() }?.let { userVal = it } }
        }
        for (i in 0 until n.childCount) visit(n.getChildAt(i))
    }
    for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)
    // A lone text field right before a password field is almost always the username.
    return ParsedForm(users.take(2), passes.take(2), web, userVal, passVal)
}

/**
 * Android Autofill service: offers logins from the Gecko Browser vault in other apps and browsers.
 * Every fill goes through [AutofillAuthActivity], which needs a fingerprint or the master password.
 * Apps are only offered a login after the person links that app to a site themselves.
 */
class GbAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val pkg = structure.activityComponent.packageName
        if (pkg == packageName) return callback.onSuccess(null) // the browser fills its own pages itself
        val links = AutofillLinks(this)
        if (links.isBlocked(pkg)) return callback.onSuccess(null)
        val form = parseStructure(structure)
        if (form.password.isEmpty() && form.username.isEmpty()) return callback.onSuccess(null)
        val ids = (form.username + form.password).toTypedArray()

        val domain: String?
        val mode: String
        when {
            form.webDomain != null && pkg in AutofillLinks.TRUSTED_BROWSERS -> { domain = form.webDomain; mode = "fill" }
            links.domainFor(pkg) != null && links.signatureOk(pkg) -> { domain = links.domainFor(pkg); mode = "fill" }
            form.password.isEmpty() -> return callback.onSuccess(null) // don't offer linking on screens without a password
            else -> { domain = form.webDomain; mode = "link" }
        }
        val label = if (mode == "fill") "Gecko Browser · fill login for $domain" else "Gecko Browser · choose a login for this app…"
        val presentation = RemoteViews(packageName, R.layout.autofill_item).apply { setTextViewText(R.id.autofill_text, label) }
        val intent = Intent(this, AutofillAuthActivity::class.java)
            .putExtra(AutofillAuthActivity.EXTRA_MODE, mode).putExtra(AutofillAuthActivity.EXTRA_PACKAGE, pkg)
            .putExtra(AutofillAuthActivity.EXTRA_DOMAIN, domain)
            .putExtra(AutofillAuthActivity.EXTRA_USER_IDS, form.username.toTypedArray())
            .putExtra(AutofillAuthActivity.EXTRA_PASS_IDS, form.password.toTypedArray())
        val flags = PendingIntent.FLAG_CANCEL_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getActivity(this, (System.nanoTime() and 0x7fffffff).toInt(), intent, flags)
        val b = FillResponse.Builder().setAuthentication(ids, pi.intentSender, presentation)
        if (form.password.isNotEmpty()) {
            val type = SaveInfo.SAVE_DATA_TYPE_PASSWORD or (if (form.username.isNotEmpty()) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0)
            b.setSaveInfo(SaveInfo.Builder(type, form.password.toTypedArray()).apply { if (form.username.isNotEmpty()) setOptionalIds(form.username.toTypedArray()) }.build())
        }
        callback.onSuccess(b.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess()
        val pkg = structure.activityComponent.packageName
        val form = parseStructure(structure)
        val pass = form.passwordValue ?: return callback.onSuccess()
        val links = AutofillLinks(this)
        val domain = if (form.webDomain != null && pkg in AutofillLinks.TRUSTED_BROWSERS) form.webDomain else links.domainFor(pkg) ?: form.webDomain
        val intent = Intent(this, AutofillAuthActivity::class.java)
            .putExtra(AutofillAuthActivity.EXTRA_MODE, "save").putExtra(AutofillAuthActivity.EXTRA_PACKAGE, pkg)
            .putExtra(AutofillAuthActivity.EXTRA_DOMAIN, domain).putExtra(AutofillAuthActivity.EXTRA_USERNAME, form.usernameValue ?: "")
            .putExtra(AutofillAuthActivity.EXTRA_PASSWORD, pass)
        if (Build.VERSION.SDK_INT >= 28) {
            val flags = PendingIntent.FLAG_CANCEL_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_IMMUTABLE else 0)
            callback.onSuccess(PendingIntent.getActivity(this, (System.nanoTime() and 0x7fffffff).toInt(), intent, flags).intentSender)
        } else {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            callback.onSuccess()
        }
    }
}
