package app.geckobrowser.engine

import kotlinx.coroutines.suspendCancellableCoroutine
import org.mozilla.geckoview.GeckoResult
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Await a GeckoResult from a coroutine. */
suspend fun <T> GeckoResult<T>.await(): T = suspendCancellableCoroutine { cont ->
    accept({ v ->
        @Suppress("UNCHECKED_CAST")
        if (cont.isActive) cont.resume(v as T)
    }, { e -> if (cont.isActive) cont.resumeWithException(e ?: IllegalStateException("Engine error")) })
}
