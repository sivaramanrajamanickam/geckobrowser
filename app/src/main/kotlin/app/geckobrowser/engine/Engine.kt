package app.geckobrowser.engine

import android.content.Context
import android.util.Log
import app.geckobrowser.data.Prefs
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/** Owns the single GeckoRuntime (the browser engine) and maps user settings onto it. */
class Engine(context: Context, prefs: Prefs) {
    val runtime: GeckoRuntime

    init {
        val settings = GeckoRuntimeSettings.Builder()
            .contentBlocking(contentBlocking(prefs))
            .allowInsecureConnections(if (prefs.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
            .remoteDebuggingEnabled(prefs.developerMode && prefs.remoteDebugging)
            .aboutConfigEnabled(prefs.developerMode)
            .consoleOutput(false)
            .loginAutofillEnabled(true)
            .globalPrivacyControlEnabled(prefs.globalPrivacyControl)
            .javaScriptEnabled(prefs.javascript)
            .preferredColorScheme(colorScheme(prefs))
            .fontSizeFactor(prefs.fontScale)
            .extensionsWebAPIEnabled(true)
            .extensionsProcessEnabled(true)
            .lowMemoryDetection(true)
            .inputAutoZoomEnabled(false)
            .doubleTapZoomingEnabled(true)
            .webManifest(true)
            .build()
        runtime = GeckoRuntime.create(context, settings)
        applyPrivacy(prefs)
    }

    /** DNS-over-HTTPS and fingerprinting protection (both changeable at run time). */
    private fun applyPrivacy(p: Prefs) {
        val s = runtime.settings
        runCatching {
            s.setTrustedRecursiveResolverMode(when (p.dohMode) { "first" -> GeckoRuntimeSettings.TRR_MODE_FIRST; "only" -> GeckoRuntimeSettings.TRR_MODE_ONLY; else -> GeckoRuntimeSettings.TRR_MODE_OFF })
            if (p.dohMode != "off" && p.dohUri.startsWith("https://")) s.setTrustedRecursiveResolverUri(p.dohUri)
        }
        runCatching {
            s.setBaselineFingerprintingProtection(true)
            s.setFingerprintingProtection(p.fingerprintProtection)
            s.setFingerprintingProtectionPrivateBrowsing(p.fingerprintProtectionPrivate || p.fingerprintProtection)
        }
    }

    /** Live-apply settings that the engine supports changing without restart. */
    fun apply(p: Prefs) {
        val s = runtime.settings
        try {
            s.setAllowInsecureConnections(if (p.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
            s.setRemoteDebuggingEnabled(p.developerMode && p.remoteDebugging)
            s.setGlobalPrivacyControl(p.globalPrivacyControl)
            s.setJavaScriptEnabled(p.javascript)
            s.setPreferredColorScheme(colorScheme(p))
            s.setFontSizeFactor(p.fontScale)
            s.setAboutConfigEnabled(p.developerMode)
            applyPrivacy(p)
            val cb = s.contentBlocking
            cb.setAntiTracking(antiTracking(p))
            cb.setCookieBehavior(cookieBehavior(p))
            cb.setCookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            cb.setEnhancedTrackingProtectionLevel(etpLevel(p))
            cb.setSafeBrowsing(if (p.safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
            cb.setQueryParameterStrippingEnabled(p.stripTrackingParams)
            cb.setQueryParameterStrippingPrivateBrowsingEnabled(true)
            cb.setStrictSocialTrackingProtection(p.blockSocial)
        } catch (e: Exception) {
            Log.w("Engine", "Could not apply a setting", e)
        }
    }

    /** Remember-the-last text size, used for per-site text zoom when a tab is shown. */
    fun setTextZoom(factor: Float) {
        runCatching { runtime.settings.setFontSizeFactor(factor) }
    }

    companion object {
        fun colorScheme(p: Prefs) = when (p.theme) {
            "dark" -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            "light" -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        }

        fun etpLevel(p: Prefs) = when (p.geckoTrackingProtection) {
            "off" -> ContentBlocking.EtpLevel.NONE
            "standard" -> ContentBlocking.EtpLevel.DEFAULT
            else -> ContentBlocking.EtpLevel.STRICT
        }

        fun antiTracking(p: Prefs): Int {
            if (p.geckoTrackingProtection == "off") return ContentBlocking.AntiTracking.NONE
            var c = ContentBlocking.AntiTracking.NONE
            if (p.trackerBlock) c = c or ContentBlocking.AntiTracking.ANALYTIC or ContentBlocking.AntiTracking.FINGERPRINTING or
                ContentBlocking.AntiTracking.CRYPTOMINING or ContentBlocking.AntiTracking.STP or ContentBlocking.AntiTracking.EMAIL
            if (p.adBlock) c = c or ContentBlocking.AntiTracking.AD
            if (p.blockSocial) c = c or ContentBlocking.AntiTracking.SOCIAL
            if (p.geckoTrackingProtection == "strict") c = c or ContentBlocking.AntiTracking.CONTENT
            return c
        }

        fun cookieBehavior(p: Prefs) = when (p.cookiePolicy) {
            "all" -> ContentBlocking.CookieBehavior.ACCEPT_ALL
            "nothirdparty" -> ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY
            "none" -> ContentBlocking.CookieBehavior.ACCEPT_NONE
            else -> ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        }

        fun contentBlocking(p: Prefs): ContentBlocking.Settings = ContentBlocking.Settings.Builder()
            .antiTracking(antiTracking(p))
            .cookieBehavior(cookieBehavior(p))
            .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .enhancedTrackingProtectionLevel(etpLevel(p))
            .safeBrowsing(if (p.safeBrowsing) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
            .queryParameterStrippingEnabled(p.stripTrackingParams)
            .queryParameterStrippingPrivateBrowsingEnabled(true)
            .strictSocialTrackingProtection(p.blockSocial)
            .build()
    }
}
