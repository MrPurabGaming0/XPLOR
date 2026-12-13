package com.example.feature.transfers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.ConflictStrategy
import com.example.core.common.Formatters
import com.example.core.common.PathUtils
import com.example.core.storage.TransferHistoryEntity
import com.example.core.transfer.ConflictPromptState
import com.example.core.transfer.TransferStatus
import com.example.core.transfer.TransferTaskState
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.VioletPrimary

@Composable
fun TransfersScreen(
    activeTasks: List<TransferTaskState>,
    history: List<TransferHistoryEntity>,
    activeConflict: ConflictPromptState?,
    viewModel: TransfersViewModel
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Transfer Queue", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Chunked streaming with pause, resume & conflict handling",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (activeTasks.isNotEmpty()) {
                    TextButton(onClick = viewModel::clearCompleted) {
                        Text("Clear Done")
                    }
                }
            }
        }

        if (activeTasks.isEmpty()) {
            item {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                    border = BorderStroke(1.dp, CharcoalOutline)
                ) {
                    Text(
                        text = "No active transfers. Copy, move, extract, or compress files from the browser to monitor progress here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(18.dp)
                    )
                }
            }
        } else {
            items(activeTasks, key = { it.id }) { task ->
                TransferTaskCard(
                    task = task,
                    onPause = { viewModel.pause(task.id) },
                    onResume = { viewModel.resume(task.id) },
                    onCancel = { viewModel.cancel(task.id) }
                )
            }
        }

        if (history.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent History", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = viewModel::clearHistory) { Text("Clear") }
                }
            }
            items(history.take(25), key = { it.id }) { item ->
                Surface(
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalOutline),
                    shape = MaterialTheme.shapes.small
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${item.operationType} · ${item.completedItems}/${item.totalItems} items", fontWeight = FontWeight.SemiBold)
                            Text(
                                item.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.status == "COMPLETED") StatusSuccess else StatusWarning
                            )
                        }
                        Text(
                            "${PathUtils.nameOf(item.sourcePath)} → ${item.destinationPath.ifEmpty { "Deleted" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        item.errorMessage?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = StatusError)
                        }
                    }
                }
            }
        }
    }

    activeConflict?.let { conflict ->
        ConflictDialog(
            conflict = conflict,
            onResolve = { strategy, applyAll -> viewModel.resolveConflict(strategy, applyAll) }
        )
    }
}

@Composable
private fun TransferTaskCard(
    task: TransferTaskState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val statusColor = when (task.status) {
        TransferStatus.COMPLETED -> StatusSuccess
        TransferStatus.FAILED, TransferStatus.PARTIAL_INTERRUPTED -> StatusError
        TransferStatus.PAUSED, TransferStatus.AWAITING_CONFLICT -> StatusWarning
        else -> CyanSecondary
    }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = CharcoalCard),
        border = BorderStroke(1.dp, CharcoalOutline)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${task.sourcePaths.firstOrNull()?.let { PathUtils.nameOf(it) } ?: ""} → ${task.destinationPath.ifEmpty { "Trash" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(task.status.name, style = MaterialTheme.typography.labelMedium, color = statusColor)
            }

            if (task.currentFileName.isNotEmpty()) {
                Text("Current: ${task.currentFileName}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            LinearProgressIndicator(
                progress = { task.progressFraction },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = VioletPrimary
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${Formatters.bytes(task.completedBytes)} / ${Formatters.bytes(task.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall
                )
                if (task.status == TransferStatus.RUNNING) {
                    Text(
                        "${Formatters.speed(task.speedBytesPerSec)} · ETA ${Formatters.eta(task.etaSeconds)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanSecondary
                    )
                }
            }

            task.partialReport?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = StatusWarning)
            }
            task.errorMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = StatusError)
            }

            if (task.status == TransferStatus.RUNNING || task.status == TransferStatus.PAUSED) {
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    if (task.status == TransferStatus.RUNNING) {
                        IconButton(onClick = onPause, modifier = Modifier.testTag("transfer_pause_${task.id}")) {
                            Icon(Icons.Filled.Pause, contentDescription = "Pause")
                        }
                    } else {
                        IconButton(onClick = onResume, modifier = Modifier.testTag("transfer_resume_${task.id}")) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Resume")
                        }
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.testTag("transfer_cancel_${task.id}")) {
                        Icon(Icons.Filled.Cancel, contentDescription = "Cancel", tint = StatusError)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConflictDialog(
    conflict: ConflictPromptState,
    onResolve: (ConflictStrategy, Boolean) -> Unit
) {
    var applyAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onResolve(ConflictStrategy.CANCEL, false) },
        title = { Text("Destination File Already Exists") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Source: ${conflict.sourcePath}", style = MaterialTheme.typography.bodySmall)
                Text("Destination: ${conflict.destinationPath}", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = applyAll, onCheckedChange = { applyAll = it })
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Apply to remaining conflicts in this queue", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onResolve(ConflictStrategy.SKIP, applyAll) }) { Text("Skip") }
                OutlinedButton(onClick = { onResolve(ConflictStrategy.RENAME, applyAll) }) { Text("Rename") }
                Button(onClick = { onResolve(ConflictStrategy.REPLACE, applyAll) }) { Text("Replace") }
            }
        },
        dismissButton = {
            TextButton(onClick = { onResolve(ConflictStrategy.CANCEL, false) }) { Text("Cancel") }
        }
    )
}
