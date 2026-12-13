package app.geckobrowser.engine

import app.geckobrowser.data.TabEntity
import kotlinx.coroutines.flow.MutableStateFlow
import org.mozilla.geckoview.GeckoSession

/** Runtime state of one tab. [entity] is the persisted record; [session] exists only while LIVE. */
class BrowserTab(entity: TabEntity, val private: Boolean) {
    val record = MutableStateFlow(entity)
    val entity: TabEntity get() = record.value

    var session: GeckoSession? = null
    var sessionState: GeckoSession.SessionState? = null

    val progress = MutableStateFlow(0)
    val loading = MutableStateFlow(false)
    val canGoBack = MutableStateFlow(false)
    val canGoForward = MutableStateFlow(false)
    val secure = MutableStateFlow(true)
    val certificateHost = MutableStateFlow("")
    val playingMedia = MutableStateFlow(false)
    val fullscreen = MutableStateFlow(false)
    val boosted = MutableStateFlow(false)
    val crashed = MutableStateFlow(false)
    /** true while an archived/suspended tab is reloading: UI keeps showing the saved thumbnail. */
    val restoring = MutableStateFlow(false)
    val firstPaint = MutableStateFlow(false)
    val readerable = MutableStateFlow(false)
    var pendingScrollY: Int = 0
    var lastThumbAt: Long = 0
    var activatedAt: Long = 0

    val id: String get() = entity.id
}
