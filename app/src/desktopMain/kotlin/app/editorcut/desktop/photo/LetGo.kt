package app.editorcut.desktop.photo

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Runs [work] like withContext, but on Cancel the caller goes on at once, even if the work is inside code that cannot
 * be stopped. Its result, if it still comes, goes to [drop].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T> letGo(on: CoroutineDispatcher, drop: (T) -> Unit = {}, work: suspend CoroutineScope.() -> T): T {
    val result = CoroutineScope(on + SupervisorJob()).async(block = work)
    try {
        return result.await()
    } catch (e: CancellationException) {
        // Not cancelled first: a finished result must still be dropped properly.
        result.invokeOnCompletion { if (it == null) runCatching { drop(result.getCompleted()) } }
        result.cancel()
        throw e
    }
}
