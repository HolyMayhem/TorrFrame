package tv.torrframe.features.updates

import androidx.lifecycle.ViewModel
import tv.torrframe.AppGraph

class UpdatesViewModel(private val graph: AppGraph) : ViewModel() {
    val state = graph.updates.state
    fun setAutoCheck(enabled: Boolean) = graph.updates.setAutoCheck(enabled)
    fun check() = graph.updates.check()
    fun cancel() = graph.updates.cancelDownload()
}
