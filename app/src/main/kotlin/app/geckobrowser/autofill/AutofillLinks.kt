package app.geckobrowser.autofill

import android.content.Context
import android.content.pm.PackageManager

/**
 * Which Android apps may be offered which website login. Kept in its own small preferences file so the
 * autofill service (which runs in a separate light process) can answer without starting the browser engine.
 * Nothing is ever filled into an app the person didn't link themselves, except well-known browsers
 * showing the login's own website.
 */
class AutofillLinks(context: Context) {
    // The service runs in its own light process (no browser engine); MULTI_PROCESS makes it re-read changes.
    @Suppress("DEPRECATION")
    private val sp = context.applicationContext.getSharedPreferences("autofill", Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS)
    private val pm = context.applicationContext.packageManager

    fun domainFor(pkg: String): String? = sp.getString("link:$pkg", null)
    fun link(pkg: String, domain: String) = sp.edit().putString("link:$pkg", domain).remove("block:$pkg").apply()
    fun unlink(pkg: String) = sp.edit().remove("link:$pkg").apply()
    fun links(): Map<String, String> = sp.all.filterKeys { it.startsWith("link:") }.map { it.key.removePrefix("link:") to it.value.toString() }.toMap()

    fun isBlocked(pkg: String) = sp.getBoolean("block:$pkg", false)
    fun block(pkg: String) = sp.edit().putBoolean("block:$pkg", true).remove("link:$pkg").apply()
    fun unblock(pkg: String) = sp.edit().remove("block:$pkg").apply()
    fun blocked(): List<String> = sp.all.keys.filter { it.startsWith("block:") }.map { it.removePrefix("block:") }

    fun label(pkg: String): String = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    /** Is [pkg] installed from the same signer as when linked? Guards against a reinstalled look-alike. */
    fun signatureOk(pkg: String): Boolean {
        val now = signature(pkg) ?: return false
        val saved = sp.getString("sig:$pkg", null)
        if (saved == null) { sp.edit().putString("sig:$pkg", now).apply(); return true }
        return saved == now
    }
    fun rememberSignature(pkg: String) { signature(pkg)?.let { sp.edit().putString("sig:$pkg", it).apply() } }

    @Suppress("DEPRECATION")
    private fun signature(pkg: String): String? = runCatching {
        val sigs = if (android.os.Build.VERSION.SDK_INT >= 28)
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        sigs?.firstOrNull()?.toByteArray()?.let { app.geckobrowser.core.ImagePlan.sha256(it) }
    }.getOrNull()

    companion object {
        /** Browsers whose reported web domain is trusted for website logins. */
        val TRUSTED_BROWSERS = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix",
            "org.mozilla.focus", "com.brave.browser", "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native", "com.sec.android.app.sbrowser",
            "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser", "org.chromium.chrome", "com.heytap.browser", "com.coloros.browser",
        )
    }
}
