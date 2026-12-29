package it.rfmariano.stet.data

import android.content.res.AssetManager
import it.rfmariano.stet.domain.graph.TasteGraph
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface TasteGraphState {
    data object Loading : TasteGraphState
    data class Ready(val graph: TasteGraph) : TasteGraphState
    data object Unavailable : TasteGraphState
}

/**
 * Lazy singleton async loader for Stet's bundled CC0 taste graph (`stet_taste_graph.fcfg`).
 * Defers GZIP decompression until first access so cold-start shelf/duel sessions pay zero graph RAM/CPU.
 */
class TasteGraphStore(
    private val assetManager: AssetManager,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) {
    private val started = AtomicBoolean(false)
    private val _state = MutableStateFlow<TasteGraphState>(TasteGraphState.Loading)
    val state: StateFlow<TasteGraphState> = _state.asStateFlow()

    fun ensureLoaded() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            val graph = try {
                assetManager.open(ASSET_NAME).use { input ->
                    TasteGraph.loadFromStream(input)
                }
            } catch (_: Exception) {
                null
            }
            _state.value = if (graph != null) TasteGraphState.Ready(graph) else TasteGraphState.Unavailable
        }
    }

    companion object {
        const val ASSET_NAME = "stet_taste_graph.fcfg"
    }
}
