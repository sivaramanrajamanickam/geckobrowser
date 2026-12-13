package app.geckobrowser.core

/** The three tab states. LIVE = a running engine session; SUSPENDED = no renderer, state kept; ARCHIVED = record only. */
enum class TabState { LIVE, SUSPENDED, ARCHIVED }

/** Performance profile presets. Every value can still be changed individually in Settings. */
enum class PerformanceProfile(
    val suspendAfterMin: Int,
    val archiveAfterMin: Int,
    val maxLiveTabs: Int,
    val thumbnailWidth: Int,
    val thumbnailQuality: Int,
) {
    POWER_SAVER(suspendAfterMin = 15, archiveAfterMin = 12 * 60, maxLiveTabs = 2, thumbnailWidth = 360, thumbnailQuality = 60),
    BALANCED(suspendAfterMin = 60, archiveAfterMin = 24 * 60, maxLiveTabs = 3, thumbnailWidth = 480, thumbnailQuality = 75),
    PERFORMANCE(suspendAfterMin = 180, archiveAfterMin = 72 * 60, maxLiveTabs = 6, thumbnailWidth = 600, thumbnailQuality = 82),
}

data class LifecycleSettings(
    val autoSuspend: Boolean = true,
    val autoArchive: Boolean = true,
    /** Tabs idle at least this long may be suspended when memory is tight. */
    val eligibleAfterMin: Int = 10,
    val suspendAfterMin: Int = 60,
    val archiveAfterMin: Int = 24 * 60,
    /** After this many days, archived tabs drop their session history and keep only the record + thumbnail. */
    val deepStorageAfterDays: Int = 7,
    val maxLiveTabs: Int = 3,
    val protectedGroupIds: Set<String> = emptySet(),
)

/**
 * Per-tab priority chosen by the person. It changes *when* a tab is put to sleep; it cannot reserve RAM or CPU
 * for a tab (GeckoView shares content processes between tabs, so no such control exists).
 */
enum class TabPriority(val label: String, val timeFactor: Double) {
    CRITICAL("Critical: never put to sleep automatically", Double.POSITIVE_INFINITY),
    HIGH("High: sleeps much later", 3.0),
    NORMAL("Normal", 1.0),
    LOW("Low: sleeps early", 0.33),
}

/** What the lifecycle engine knows about one tab at decision time. */
data class TabFacts(
    val id: String,
    val state: TabState,
    val lastAccessedAt: Long,
    val isSelected: Boolean,
    val isPinned: Boolean,
    val isProtected: Boolean,
    val isBoosted: Boolean,
    val isPrivate: Boolean,
    val groupId: String?,
    val playingMedia: Boolean,
    val activeDownload: Boolean,
    val hasUnsavedForm: Boolean,
    val isLoading: Boolean,
    val deepStored: Boolean = false,
    val priority: TabPriority = TabPriority.NORMAL,
)

sealed class TabAction {
    abstract val tabId: String
    data class Suspend(override val tabId: String, val reason: String) : TabAction()
    data class Archive(override val tabId: String, val reason: String) : TabAction()
    data class DeepStore(override val tabId: String) : TabAction()
}

/**
 * Pure decision logic for automatic suspension and archiving. No Android types, so it is unit-tested.
 * Hard rules: never touch the selected tab, pinned/protected/boosted tabs, protected groups, tabs playing
 * media, tabs with active downloads, tabs with half-filled forms or tabs still loading (possible payment
 * or upload in progress).
 */
object TabPolicy {

    fun isShielded(t: TabFacts, s: LifecycleSettings): String? = when {
        t.isSelected -> "selected"
        t.isPinned -> "pinned"
        t.isProtected -> "protected"
        t.isBoosted -> "boosted"
        t.groupId != null && t.groupId in s.protectedGroupIds -> "protected group"
        t.playingMedia -> "playing media"
        t.activeDownload -> "downloading"
        t.hasUnsavedForm -> "unsaved form"
        t.isLoading -> "loading"
        t.priority == TabPriority.CRITICAL -> "critical priority"
        else -> null
    }

    /**
     * @param batteryLow battery saver on or battery under the threshold: tabs sleep twice as early and one
     *        fewer tab may stay live.
     */
    fun decide(tabs: List<TabFacts>, s: LifecycleSettings, now: Long, memoryPressure: Boolean = false, batteryLow: Boolean = false): List<TabAction> {
        val actions = mutableListOf<TabAction>()
        val min = 60_000L
        val battery = if (batteryLow) 0.5 else 1.0
        fun limitFor(t: TabFacts, baseMin: Int): Double = baseMin * min * t.priority.timeFactor * battery
        val liveTabs = tabs.filter { it.state == TabState.LIVE }

        for (t in tabs) {
            if (t.isPrivate) continue // private tabs are never written to the archive
            if (isShielded(t, s) != null) continue
            val idle = now - t.lastAccessedAt
            when (t.state) {
                TabState.LIVE -> if (s.autoSuspend && idle >= limitFor(t, s.suspendAfterMin)) {
                    actions += TabAction.Suspend(t.id, "idle ${idle / min} min")
                }
                TabState.SUSPENDED -> if (s.autoArchive && idle >= limitFor(t, s.archiveAfterMin)) {
                    actions += TabAction.Archive(t.id, "idle ${idle / min / 60} h")
                }
                TabState.ARCHIVED -> if (!t.deepStored && idle >= s.deepStorageAfterDays * 24L * 60 * min) {
                    actions += TabAction.DeepStore(t.id)
                }
            }
        }

        // Too many live tabs (or Android says memory is low): suspend the least recently used eligible ones.
        val alreadySuspending = actions.filterIsInstance<TabAction.Suspend>().map { it.tabId }.toSet()
        val stillLive = liveTabs.filter { it.id !in alreadySuspending }
        val limit = if (memoryPressure) 1 else if (batteryLow) (s.maxLiveTabs - 1).coerceAtLeast(1) else s.maxLiveTabs
        var excess = stillLive.size - limit
        if (excess > 0) {
            val candidates = stillLive
                .filter { !it.isPrivate || memoryPressure }
                .filter { isShielded(it, s) == null }
                .filter { memoryPressure || now - it.lastAccessedAt >= s.eligibleAfterMin * min || stillLive.size > limit + 1 }
                // Low-priority tabs go first, then the least recently used.
                .sortedWith(compareByDescending<TabFacts> { it.priority.ordinal }.thenBy { it.lastAccessedAt })
            for (c in candidates) {
                if (excess <= 0) break
                actions += TabAction.Suspend(c.id, if (memoryPressure) "low memory" else "over live-tab limit")
                excess--
            }
        }
        return actions
    }
}
