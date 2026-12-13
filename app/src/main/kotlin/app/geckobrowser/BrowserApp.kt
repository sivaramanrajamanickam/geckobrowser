package app.geckobrowser

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.launch
import java.io.File

class BrowserApp : Application() {
    private var _graph: AppGraph? = null
    val graph: AppGraph get() = _graph ?: AppGraph(this).also { _graph = it; it.start() }

    override fun onCreate() {
        super.onCreate()
        // GeckoView runs web content in child processes of this same app. Only the main process owns the browser.
        if (!isMainProcess()) return
        graph
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                val g = _graph ?: return
                g.scope.launch { g.tabs.flushAll() }
                if (g.settings.current.clearOnExit) g.scope.launch { g.data.standardClear(setOf(app.geckobrowser.engine.ClearItem.CACHE, app.geckobrowser.engine.ClearItem.COOKIES, app.geckobrowser.engine.ClearItem.SITE_STORAGE)) }
            }
            override fun onStart(owner: LifecycleOwner) { _graph?.tabs?.startLifecycle() }
        })
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        _graph?.tabs?.onTrimMemory(level)
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trim('\u0000', ' ') }.getOrDefault(packageName)
        return name == packageName
    }
}

val Context.graph: AppGraph get() = (applicationContext as BrowserApp).graph
