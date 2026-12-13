package com.example.feature.transfers

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.XplorContainer
import com.example.core.common.ConflictStrategy
import com.example.core.storage.TransferHistoryEntity
import com.example.core.transfer.ConflictPromptState
import com.example.core.transfer.TransferTaskState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TransfersViewModel(
    application: Application,
    private val container: XplorContainer
) : AndroidViewModel(application) {
    val activeTasks: StateFlow<List<TransferTaskState>> = container.transferManager.tasks
    val activeConflict: StateFlow<ConflictPromptState?> = container.transferManager.activeConflict
    val history: StateFlow<List<TransferHistoryEntity>> = container.transferHistoryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun pause(taskId: String) = container.transferManager.pauseTask(taskId)
    fun resume(taskId: String) = container.transferManager.resumeTask(taskId)
    fun cancel(taskId: String) = container.transferManager.cancelTask(taskId)
    fun clearCompleted() = container.transferManager.clearCompleted()
    fun resolveConflict(strategy: ConflictStrategy, applyToAll: Boolean) =
        container.transferManager.resolveConflict(strategy, applyToAll)

    fun clearHistory() {
        viewModelScope.launch { container.transferHistoryRepository.clearFinished() }
    }
}
