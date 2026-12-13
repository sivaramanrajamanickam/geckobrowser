package app.geckobrowser

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.geckobrowser.data.ResourceLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scheduled maintenance (every 6 hours, battery-friendly, no wake-ups in between): archive idle tabs,
 * deep-store old archives, enforce storage quotas, expire history, refresh filter lists weekly,
 * check userscript updates.
 */
class MaintenanceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = applicationContext.graph
        withContext(Dispatchers.Main) { g.tabs.runPolicy(memoryPressure = false) }
        g.data.expireHistory()
        if (g.settings.current.autoCleanup) g.data.enforceQuotas()
        runCatching { g.filters.update(g.settings.current, force = false) }
        runCatching { g.addons.updateScripts() }
        val t = g.tabs.tabs.value
        g.db.misc().log(ResourceLogEntity(at = System.currentTimeMillis(), totalPssKb = g.resources.sample().totalRssKb,
            liveTabs = t.count { it.session != null }, suspendedTabs = t.count { it.entity.state == "SUSPENDED" }, archivedTabs = t.count { it.entity.state == "ARCHIVED" }))
        g.db.misc().trimLogs(System.currentTimeMillis() - 7L * 86_400_000)
        return Result.success()
    }
}
