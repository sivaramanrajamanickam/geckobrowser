package app.geckobrowser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UrlToolsTest {
    @Test fun hostsBecomeHttps() {
        assertEquals(UrlTools.Input.Url("https://example.com"), UrlTools.parseInput("example.com"))
        assertEquals(UrlTools.Input.Url("https://example.com/a?b=1"), UrlTools.parseInput(" example.com/a?b=1 "))
        assertEquals(UrlTools.Input.Url("http://localhost:8080"), UrlTools.parseInput("localhost:8080"))
        assertEquals(UrlTools.Input.Url("http://192.168.1.1"), UrlTools.parseInput("192.168.1.1"))
    }
    @Test fun wordsAreSearches() {
        assertEquals(UrlTools.Input.Search("chromium memory android"), UrlTools.parseInput("chromium memory android"))
        assertEquals(UrlTools.Input.Search("kotlin"), UrlTools.parseInput("kotlin"))
    }
    @Test fun dangerousSchemesBlocked() {
        assertTrue(UrlTools.parseInput("javascript:alert(1)") is UrlTools.Input.Blocked)
        assertTrue(UrlTools.parseInput("file:///sdcard/x") is UrlTools.Input.Blocked)
        assertTrue(UrlTools.parseInput("about:config") is UrlTools.Input.Url)
    }
    @Test fun trackingStripped() {
        assertEquals("https://a.com/p?id=3#x", UrlTools.stripTracking("https://a.com/p?utm_source=tw&id=3&fbclid=9#x"))
        assertEquals("https://a.com/p", UrlTools.stripTracking("https://a.com/p?utm_medium=e"))
    }
    @Test fun duplicateKeysMatchEquivalentUrls() {
        assertEquals(UrlTools.duplicateKey("https://www.a.com/p/?utm_source=x"), UrlTools.duplicateKey("http://a.com/p#top"))
        assertFalse(UrlTools.duplicateKey("https://a.com/p?id=1") == UrlTools.duplicateKey("https://a.com/p?id=2"))
    }
    @Test fun domains() {
        assertEquals("news.bbc.co.uk", UrlTools.host("https://www.news.bbc.co.uk/x"))
        assertEquals("bbc.co.uk", UrlTools.baseDomain("https://news.bbc.co.uk/x"))
        assertEquals("google.com", UrlTools.baseDomain("https://mail.google.com"))
        assertTrue(UrlTools.isDangerousDownload("setup.APK"))
        assertFalse(UrlTools.isDangerousDownload("photo.jpg"))
    }
}

class TabPolicyTest {
    private val min = 60_000L
    private fun tab(id: String, state: TabState, idleMin: Long, now: Long, f: (TabFacts) -> TabFacts = { it }) = f(
        TabFacts(id, state, now - idleMin * min, isSelected = false, isPinned = false, isProtected = false, isBoosted = false,
            isPrivate = false, groupId = null, playingMedia = false, activeDownload = false, hasUnsavedForm = false, isLoading = false))

    @Test fun idleTabsMoveDownStates() {
        val now = 100_000_000_000L
        val s = LifecycleSettings(suspendAfterMin = 60, archiveAfterMin = 1440, maxLiveTabs = 10)
        val a = TabPolicy.decide(listOf(tab("a", TabState.LIVE, 61, now), tab("b", TabState.SUSPENDED, 1500, now), tab("c", TabState.LIVE, 5, now)), s, now)
        assertTrue(a.any { it is TabAction.Suspend && it.tabId == "a" })
        assertTrue(a.any { it is TabAction.Archive && it.tabId == "b" })
        assertFalse(a.any { it.tabId == "c" })
    }

    @Test fun shieldedTabsAreNeverTouched() {
        val now = 100_000_000_000L
        val s = LifecycleSettings(maxLiveTabs = 0, protectedGroupIds = setOf("g"))
        val tabs = listOf(
            tab("pinned", TabState.LIVE, 999, now) { it.copy(isPinned = true) },
            tab("media", TabState.LIVE, 999, now) { it.copy(playingMedia = true) },
            tab("dl", TabState.LIVE, 999, now) { it.copy(activeDownload = true) },
            tab("form", TabState.LIVE, 999, now) { it.copy(hasUnsavedForm = true) },
            tab("sel", TabState.LIVE, 999, now) { it.copy(isSelected = true) },
            tab("boost", TabState.LIVE, 999, now) { it.copy(isBoosted = true) },
            tab("grp", TabState.LIVE, 999, now) { it.copy(groupId = "g") },
            tab("loading", TabState.LIVE, 999, now) { it.copy(isLoading = true) },
        )
        assertTrue(TabPolicy.decide(tabs, s, now, memoryPressure = true).isEmpty())
    }

    @Test fun overLimitSuspendsLeastRecentlyUsed() {
        val now = 100_000_000_000L
        val s = LifecycleSettings(suspendAfterMin = 600, maxLiveTabs = 2, eligibleAfterMin = 10)
        val tabs = listOf(tab("new", TabState.LIVE, 1, now), tab("mid", TabState.LIVE, 20, now), tab("old", TabState.LIVE, 30, now))
        val a = TabPolicy.decide(tabs, s, now)
        assertEquals(listOf("old"), a.map { it.tabId })
    }

    @Test fun prioritiesChangeTiming() {
        val now = 100_000_000_000L
        val s = LifecycleSettings(suspendAfterMin = 60, maxLiveTabs = 10)
        val tabs = listOf(
            tab("crit", TabState.LIVE, 9999, now) { it.copy(priority = TabPriority.CRITICAL) },
            tab("high", TabState.LIVE, 90, now) { it.copy(priority = TabPriority.HIGH) },
            tab("low", TabState.LIVE, 25, now) { it.copy(priority = TabPriority.LOW) },
            tab("norm", TabState.LIVE, 61, now),
        )
        assertEquals(setOf("low", "norm"), TabPolicy.decide(tabs, s, now).map { it.tabId }.toSet())
        // Under pressure the low-priority tab is chosen before an older normal one; critical stays.
        val p = TabPolicy.decide(listOf(tab("crit", TabState.LIVE, 50, now) { it.copy(priority = TabPriority.CRITICAL) },
            tab("old", TabState.LIVE, 40, now), tab("low", TabState.LIVE, 15, now) { it.copy(priority = TabPriority.LOW) }),
            LifecycleSettings(suspendAfterMin = 600, maxLiveTabs = 2), now)
        assertEquals(listOf("low"), p.map { it.tabId })
    }

    @Test fun lowBatterySleepsEarlier() {
        val now = 100_000_000_000L
        val s = LifecycleSettings(suspendAfterMin = 60, maxLiveTabs = 10)
        val tabs = listOf(tab("a", TabState.LIVE, 35, now))
        assertTrue(TabPolicy.decide(tabs, s, now).isEmpty())
        assertEquals(listOf("a"), TabPolicy.decide(tabs, s, now, batteryLow = true).map { it.tabId })
    }

    @Test fun privateTabsNeverArchived() {
        val now = 100_000_000_000L
        val a = TabPolicy.decide(listOf(tab("p", TabState.SUSPENDED, 99999, now) { it.copy(isPrivate = true) }), LifecycleSettings(), now)
        assertTrue(a.isEmpty())
    }
}

class ImagePlanTest {
    @Test fun neverUpscalesAndKeepsAspect() {
        val t = ImagePlan.target(1080, 2400, CompressionProfile.BALANCED)
        assertEquals(480, t.width); assertEquals(1066, t.height); assertEquals(800, t.cropHeight)
        assertEquals(300, ImagePlan.target(300, 300, CompressionProfile.BALANCED).width)
        assertEquals(320, ImagePlan.target(1080, 2400, CompressionProfile.HIGH, lowStorage = true).width)
    }
    @Test fun dedupHashIsStable() {
        assertEquals(ImagePlan.sha256("abc".toByteArray()), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }
    @Test fun evictionSkipsProtectedAndOldestFirst() {
        val items = listOf(StoredItem("a", "t", 100, 1, false), StoredItem("b", "t", 100, 2, true), StoredItem("c", "t", 100, 3, false))
        assertEquals(listOf("a"), StoragePlanner.evict(items, 200))
        assertEquals(listOf("a", "c"), StoragePlanner.evict(items, 50))
        assertTrue(StoragePlanner.evict(items, 1000).isEmpty())
    }
}

class FilterEngineTest {
    private val list = """
        [Adblock Plus 2.0]
        ! comment
        ||ads.example.com^
        ||tracker.net^${'$'}third-party
        @@||good.ads.example.com^
        /banner/*/ad_
        ##.ad-banner
        news.com##.sponsored
        @@||shop.com^${'$'}document
        ||x.com^${'$'}redirect=noop.js
        0.0.0.0 malware.bad
    """.trimIndent()

    @Test fun parsesAndMatches() {
        val p = FilterEngine.parse(list, FilterCategory.ADS)
        val c = FilterEngine.compile(p)
        assertNotNull(FilterEngine.matches(c, "https://ads.example.com/x.js", "site.com"))
        assertNotNull(FilterEngine.matches(c, "https://cdn.ads.example.com/x.js", "site.com"))
        assertNull(FilterEngine.matches(c, "https://good.ads.example.com/x.js", "site.com"))
        assertNotNull(FilterEngine.matches(c, "https://tracker.net/p", "site.com"))
        assertNull(FilterEngine.matches(c, "https://tracker.net/p", "tracker.net"))
        assertNotNull(FilterEngine.matches(c, "https://cdn.com/banner/300/ad_1.png", "site.com"))
        assertNull(FilterEngine.matches(c, "https://ads.example.com/x.js", "shop.com"))
        assertNotNull(FilterEngine.matches(c, "https://malware.bad/", "site.com"))
        assertTrue(".ad-banner" in c.genericCosmetic)
        assertEquals(listOf(".sponsored"), c.siteCosmetic["news.com"])
        assertFalse(c.blockHosts.containsKey("x.com"))
    }
    @Test fun categoriesCanBeSwitchedOff() {
        val p = FilterEngine.parse("||ads.example.com^", FilterCategory.ADS)
        FilterEngine.parse("||track.example.org^", FilterCategory.TRACKERS, p)
        val c = FilterEngine.compile(p, setOf(FilterCategory.ADS))
        assertNull(FilterEngine.matches(c, "https://ads.example.com/", "a.com"))
        assertNotNull(FilterEngine.matches(c, "https://track.example.org/", "a.com"))
    }
}

class VaultCryptoTest {
    private val fast = KdfParams(memoryKiB = 1024, iterations = 1)
    @Test fun sealAndOpenRoundTrip() {
        val box = VaultCrypto.seal("correct horse".toCharArray(), "secret".toByteArray(), "test", fast)
        val json = VaultCrypto.toJson(box)
        assertEquals("secret", String(VaultCrypto.open("correct horse".toCharArray(), VaultCrypto.fromJson(json))))
    }
    @Test fun wrongPasswordFails() {
        val box = VaultCrypto.seal("a".toCharArray(), "secret".toByteArray(), "test", fast)
        try { VaultCrypto.open("b".toCharArray(), box); fail("should fail") } catch (_: javax.crypto.AEADBadTagException) {}
    }
    @Test fun noncesAreUnique() {
        val key = VaultCrypto.randomBytes(32)
        val a = VaultCrypto.encrypt(key, "x".toByteArray()); val b = VaultCrypto.encrypt(key, "x".toByteArray())
        assertFalse(a.copyOfRange(0, 12).contentEquals(b.copyOfRange(0, 12)))
        assertEquals("x", String(VaultCrypto.decrypt(key, a)))
    }
    @Test fun argon2idKnownAnswer() {
        // RFC 9106 style sanity: same input -> same key, different salt -> different key
        val k1 = VaultCrypto.deriveKey("pw".toCharArray(), ByteArray(16) { 1 }, fast)
        val k2 = VaultCrypto.deriveKey("pw".toCharArray(), ByteArray(16) { 1 }, fast)
        val k3 = VaultCrypto.deriveKey("pw".toCharArray(), ByteArray(16) { 2 }, fast)
        assertTrue(k1.contentEquals(k2)); assertFalse(k1.contentEquals(k3))
    }
    @Test fun generatorAndStrength() {
        val p = PasswordTools.generate(24)
        assertEquals(24, p.length)
        assertTrue(p.any { it.isUpperCase() } && p.any { it.isDigit() } && p.any { !it.isLetterOrDigit() })
        assertEquals(0, PasswordTools.strength("password").score)
        assertTrue(PasswordTools.strength(p).score >= 3)
    }
}

class BridgeTest {
    private val html = """
        <!DOCTYPE NETSCAPE-Bookmark-file-1>
        <DL><p>
            <DT><H3>Bar</H3>
            <DL><p>
                <DT><A HREF="https://a.com/" ADD_DATE="1700000000" TAGS="x,y">A &amp; B</A>
                <DT><H3>Sub</H3>
                <DL><p>
                    <DT><A HREF="https://b.com/">B</A>
                </DL><p>
            </DL><p>
            <DT><A HREF="https://c.com/">C</A>
        </DL><p>
    """.trimIndent()

    @Test fun netscapeRoundTrip() {
        val items = BrowserBridge.parseNetscape(html)
        assertEquals(3, items.size)
        assertEquals(listOf("Bar"), items[0].folder); assertEquals("A & B", items[0].title); assertEquals(listOf("x", "y"), items[0].tags)
        assertEquals(1_700_000_000_000L, items[0].addedAt)
        assertEquals(listOf("Bar", "Sub"), items[1].folder)
        assertEquals(emptyList<String>(), items[2].folder)
        val again = BrowserBridge.parseNetscape(BrowserBridge.exportNetscape(items))
        assertEquals(items.map { it.url to it.folder }.toSet(), again.map { it.url to it.folder }.toSet())
    }
    @Test fun detectsFormats() {
        assertEquals(ImportFormat.NETSCAPE_HTML, BrowserBridge.detect(html))
        assertEquals(ImportFormat.CHROME_JSON, BrowserBridge.detect("""{"roots":{"bookmark_bar":{"children":[]}}}"""))
        assertEquals(ImportFormat.CSV, BrowserBridge.detect("url,title\nhttps://a.com,A"))
        assertEquals(ImportFormat.TEXT, BrowserBridge.detect("see https://a.com and https://b.com."))
    }
    @Test fun chromeJson() {
        val j = """{"roots":{"bookmark_bar":{"name":"Bookmarks bar","type":"folder","children":[{"type":"url","name":"A","url":"https://a.com","date_added":"13300000000000000"},{"type":"folder","name":"F","children":[{"type":"url","name":"B","url":"https://b.com"}]}]}}}"""
        val r = BrowserBridge.parse(j)
        assertEquals(2, r.items.size); assertEquals(listOf("Bookmarks bar", "F"), r.items[1].folder)
        assertTrue(r.items[0].addedAt > 1_600_000_000_000L)
    }
    @Test fun csvAndText() {
        val c = BrowserBridge.parse("title,url\n\"Hello, world\",https://a.com\nX,https://b.com")
        assertEquals("Hello, world", c.items[0].title)
        assertEquals(2, BrowserBridge.parse("https://a.com, https://b.com. https://a.com").items.size)
    }
    @Test fun pastedListWithGroups() {
        val r = BrowserBridge.parse("1. https://www.google.com/search?q=a&amp;sca_esv=1\n\n# Reading\n2. https://a.com/x\nWork stuff:\nhttps://b.com, https://a.com/x")
        assertEquals(ImportFormat.TEXT, r.format)
        assertEquals(3, r.items.size)
        assertEquals("https://www.google.com/search?q=a&sca_esv=1", r.items[0].url)
        assertEquals(null, r.items[0].group)
        assertEquals("Reading", r.items[1].group)
        assertEquals("Work stuff", r.items[2].group)
    }
    @Test fun duplicatesFlagged() {
        val items = listOf(ImportItem("https://a.com/?utm_source=x"), ImportItem("https://b.com"), ImportItem("https://b.com/"))
        assertEquals(setOf(0, 2), BrowserBridge.duplicates(items, listOf("https://www.a.com")))
    }
    @Test fun sessionJsonRoundTrip() {
        val s = SessionPackage(exportedAt = 1, tabs = listOf(SessionPackage.TabOut("https://a.com", "A", "ARCHIVED", null, null, true, 1, 2)))
        val r = BrowserBridge.parse(BrowserBridge.encodeSession(s))
        assertEquals(ImportFormat.SESSION_JSON, r.format); assertEquals(1, r.items.size); assertTrue(r.items[0].pinned)
    }
}

class UserScriptTest {
    private val src = """
        // ==UserScript==
        // @name        Dark Wiki
        // @version     1.2.0
        // @match       https://*.wikipedia.org/*
        // @exclude-match https://*.wikipedia.org/wiki/Special:*
        // @run-at      document-start
        // @grant       GM_addStyle
        // ==/UserScript==
        GM_addStyle('body{background:#000}')
    """.trimIndent()

    @Test fun parsesHeader() {
        val m = UserScripts.parse(src)
        assertEquals("Dark Wiki", m.name); assertEquals("document-start", m.runAt); assertEquals(listOf("GM_addStyle"), m.grants)
        assertTrue(UserScripts.unsupportedGrants(m).isEmpty())
    }
    @Test fun matching() {
        val m = UserScripts.parse(src)
        assertTrue(UserScripts.appliesTo(m, "https://en.wikipedia.org/wiki/Cat"))
        assertTrue(UserScripts.appliesTo(m, "https://wikipedia.org/"))
        assertFalse(UserScripts.appliesTo(m, "https://en.wikipedia.org/wiki/Special:Random"))
        assertFalse(UserScripts.appliesTo(m, "https://evilwikipedia.org/"))
        assertFalse(UserScripts.appliesTo(m, "http://example.com/"))
    }
    @Test fun rejectsBadScripts() {
        try { UserScripts.parse("alert(1)"); fail() } catch (_: UserScripts.InvalidScript) {}
        try { UserScripts.parse("// ==UserScript==\n// @name X\n// ==/UserScript=="); fail() } catch (_: UserScripts.InvalidScript) {}
    }
    @Test fun versions() {
        assertTrue(UserScripts.compareVersions("1.10.0", "1.9") > 0)
        assertEquals(0, UserScripts.compareVersions("1.0", "1.0.0"))
    }
}

class MarketTest {
    @Test fun parsesCatalog() {
        val c = Market.parse("""{"format":"geckobrowser-market","version":1,"items":[
            {"id":"dark-wiki","type":"userscript","name":"Dark Wiki","version":"1.0.0","url":"scripts/dark-wiki.user.js"},
            {"id":"tab-saver","type":"extension","name":"Tab Saver","version":"1.0","url":"https://x.org/tab-saver.xpi"}]}""")
        assertEquals(2, c.items.size)
        assertEquals("https://raw.githubusercontent.com/u/r/main/market/scripts/dark-wiki.user.js",
            Market.resolve("https://raw.githubusercontent.com/u/r/main/market/catalog.json", c.items[0].url))
    }
    @Test fun rejectsBadItems() {
        try { Market.parse("""{"format":"geckobrowser-market","version":1,"items":[{"id":"Bad Id","type":"userscript","name":"x","version":"1","url":"a.user.js"}]}"""); fail() } catch (_: IllegalArgumentException) {}
        try { Market.parse("""{"format":"geckobrowser-market","version":1,"items":[{"id":"ok","type":"extension","name":"x","version":"1","url":"a.zip"}]}"""); fail() } catch (_: IllegalArgumentException) {}
    }
    @Test fun githubShortcut() {
        assertEquals("https://raw.githubusercontent.com/me/addons/main/market/catalog.json", Market.catalogUrlFrom("github.com/me/addons"))
    }

    @Test fun userscriptRequireResourceConnect() {
        val src = """
            // ==UserScript==
            // @name Lib user
            // @match https://example.com/*
            // @require https://cdn.example.org/lib.js#sha256=${"a".repeat(64)}
            // @resource logo https://cdn.example.org/logo.png
            // @connect api.example.org
            // @grant GM_getResourceURL
            // @grant GM_cookie
            // ==/UserScript==
        """.trimIndent()
        val m = UserScripts.parse(src)
        assertEquals(listOf("https://cdn.example.org/lib.js#sha256=" + "a".repeat(64)), m.requires)
        assertEquals("https://cdn.example.org/logo.png", m.resources["logo"])
        assertEquals(listOf("api.example.org"), m.connect)
        assertEquals(listOf("GM_cookie"), UserScripts.unsupportedGrants(m))
        val (u, h) = UserScripts.integrity(m.requires[0])
        assertEquals("https://cdn.example.org/lib.js", u)
        assertEquals("a".repeat(64), h)
        assertEquals(null, UserScripts.integrity("https://x/y.js").second)
    }

    @Test fun extensionCompatibility() {
        val ok = ExtensionCompat.check(listOf("storage", "tabs", "<all_urls>"), 2, listOf("background"), true)
        assertEquals(ExtensionCompat.Level.SUPPORTED, ok.verdict)
        val partial = ExtensionCompat.check(listOf("storage", "bookmarks"), 2, emptyList(), true)
        assertEquals(ExtensionCompat.Level.PARTIAL, partial.verdict)
        val bad = ExtensionCompat.check(listOf("nativeMessaging"), 2, emptyList(), true)
        assertEquals(ExtensionCompat.Level.UNSUPPORTED, bad.verdict)
        assertTrue(ExtensionCompat.isChromePackage("https://x/a.crx", ByteArray(0)))
        assertTrue(ExtensionCompat.isChromePackage("https://x/a", "Cr24xxxx".toByteArray()))
        assertFalse(ExtensionCompat.isChromePackage("https://x/a.xpi", "PK\u0003\u0004".toByteArray()))
    }

    @Test fun passwordCsvRoundTrip() {
        val rows = listOf(PasswordCsv.Row("Mail", "https://mail.example.com/", "me@x.com", "p,a\"ss", "line1\nline2"))
        val text = PasswordCsv.write(rows)
        assertEquals(rows, PasswordCsv.parse(text))
        val ff = "\"url\",\"username\",\"password\",\"httpRealm\"\n\"https://a.com\",\"u\",\"p\",\"\"\n"
        val r = PasswordCsv.parse(ff).single()
        assertEquals("a.com", r.title); assertEquals("u", r.username); assertEquals("p", r.password)
    }

    @Test fun recoveryKeyFormat() {
        val k = RecoveryKey.generate()
        assertEquals(39, k.length)
        assertEquals(k, RecoveryKey.normalize(k.lowercase().replace("-", " ")))
        assertNull(RecoveryKey.normalize("abc"))
    }
}
