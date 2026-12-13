package app.geckobrowser.engine

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ProcessStat(val pid: Int, val name: String, val kind: String, val rssKb: Long, val cpuPercent: Double)

data class ResourceSnapshot(
    val processes: List<ProcessStat>,
    val totalRssKb: Long,
    val deviceAvailKb: Long,
    val deviceTotalKb: Long,
    val lowMemory: Boolean,
    val rxKbPerSec: Double,
    val txKbPerSec: Double,
    val at: Long,
)

/**
 * Browser task manager. Measures the app's own processes (browser UI, Gecko content/"tab" processes,
 * GPU, extensions) from /proc. Android does not tell us which web page uses which byte inside a content
 * process, so per-tab figures shown in the UI are labelled as estimates.
 */
class Resources(private val context: Context) {
    private val am = context.getSystemService(ActivityManager::class.java)
    private val pageKb = 4L
    private var lastCpu = HashMap<Int, Long>()
    private var lastAt = 0L
    private var lastRx = -1L
    private var lastTx = -1L

    suspend fun sample(): ResourceSnapshot = withContext(Dispatchers.IO) {
        val now = SystemClock.elapsedRealtime()
        val elapsedMs = if (lastAt == 0L) 0L else now - lastAt
        val ticksPerSec = 100.0
        val procs = am.runningAppProcesses.orEmpty().filter { it.uid == Process.myUid() }.map { p ->
            val rss = readRssKb(p.pid)
            val cpuTicks = readCpuTicks(p.pid)
            val prev = lastCpu[p.pid]
            val cpu = if (prev != null && elapsedMs > 0) ((cpuTicks - prev) / ticksPerSec) / (elapsedMs / 1000.0) * 100.0 else 0.0
            lastCpu[p.pid] = cpuTicks
            ProcessStat(p.pid, p.processName, kind(p.processName), rss, cpu.coerceIn(0.0, 800.0))
        }
        lastAt = now
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        val secs = elapsedMs / 1000.0
        val rxRate = if (lastRx >= 0 && secs > 0 && rx >= 0) (rx - lastRx) / 1024.0 / secs else 0.0
        val txRate = if (lastTx >= 0 && secs > 0 && tx >= 0) (tx - lastTx) / 1024.0 / secs else 0.0
        lastRx = rx; lastTx = tx
        ResourceSnapshot(procs, procs.sumOf { it.rssKb }, mi.availMem / 1024, mi.totalMem / 1024, mi.lowMemory, rxRate, txRate, System.currentTimeMillis())
    }

    private fun kind(name: String): String = when {
        !name.contains(':') -> "Browser"
        name.contains("tab") -> "Web content"
        name.contains("gpu") -> "Graphics (GPU)"
        name.contains("media") -> "Media"
        name.contains("socket") || name.contains("net") -> "Network"
        name.contains("extension") -> "Extensions"
        name.contains("utility") -> "Utility"
        else -> name.substringAfter(':')
    }

    private fun readRssKb(pid: Int): Long = runCatching {
        File("/proc/$pid/statm").readText().trim().split(' ')[1].toLong() * pageKb
    }.getOrDefault(0L)

    private fun readCpuTicks(pid: Int): Long = runCatching {
        val s = File("/proc/$pid/stat").readText()
        val f = s.substring(s.lastIndexOf(')') + 2).split(' ')
        f[11].toLong() + f[12].toLong() // utime + stime (fields 14, 15)
    }.getOrDefault(0L)
}
