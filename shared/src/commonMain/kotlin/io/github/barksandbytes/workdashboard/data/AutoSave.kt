package io.github.barksandbytes.workdashboard.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Saves the store a moment after each change. [save] gets the serialized data; a failure is
 * reported through [onError] and retried on the next change. Nothing is saved while [blocked]
 * (data that couldn't be read must never be overwritten).
 */
@OptIn(FlowPreview::class)
fun CoroutineScope.autoSave(store: Store, blocked: () -> Boolean, onError: (Throwable) -> Unit, save: suspend (String) -> Unit) = launch {
    store.version.drop(1).debounce(300).collect {
        if (blocked()) return@collect
        runCatching { save(store.serialize()) }.onFailure(onError)
    }
}
