package com.example.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.archive.ArchiveCompressionLevel
import com.example.core.archive.ArchiveFormat
import com.example.core.common.DuplicateGroup
import com.example.core.common.FileComparisonResult
import com.example.core.common.FileEntry
import com.example.core.common.FolderStats
import com.example.core.common.Formatters
import com.example.core.common.PathUtils
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess

@Composable
fun SingleNameDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun BatchRenameDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (prefix: String, suffix: String) -> Unit
) {
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("_renamed") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Batch Rename ($count items)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text("Prefix") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = suffix,
                    onValueChange = { suffix = it },
                    label = { Text("Suffix (before extension)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(prefix, suffix) }, enabled = prefix.isNotEmpty() || suffix.isNotEmpty()) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun DeleteConfirmDialog(
    paths: List<String>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm Permanent Deletion") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Delete ${paths.size} selected item(s)? This cannot be undone.")
                paths.take(5).forEach { p ->
                    Text(
                        text = "• ${PathUtils.nameOf(p)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (paths.size > 5) {
                    Text("...and ${paths.size - 5} more", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = StatusError)
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PropertiesDialog(
    entry: FileEntry,
    folderStats: FolderStats?,
    isCalculatingStats: Boolean,
    onCalculateFolderSize: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PropertyRow("Path", entry.path)
                PropertyRow("Provider", entry.providerSource.name)
                PropertyRow("Type", if (entry.isDirectory) "Directory" else entry.mimeType)
                PropertyRow("Size", if (entry.isDirectory) "Tap below to calculate" else Formatters.bytes(entry.sizeBytes))
                if (entry.permissions.isNotEmpty()) PropertyRow("Permissions", entry.permissions)
                PropertyRow("Modified", Formatters.dateTime(entry.lastModifiedMillis))

                if (entry.isDirectory) {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (isCalculatingStats) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Calculating folder size...")
                        }
                    } else if (folderStats != null) {
                        Surface(
                            color = CharcoalCard,
                            border = BorderStroke(1.dp, CharcoalOutline),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                Text("Total: ${Formatters.bytes(folderStats.totalSizeBytes)}", fontWeight = FontWeight.Bold, color = CyanSecondary)
                                Text("${folderStats.fileCount} files · ${folderStats.directoryCount} folders", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    } else {
                        OutlinedButton(onClick = onCalculateFolderSize, modifier = Modifier.fillMaxWidth()) {
                            Text("Calculate Folder Size")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun PropertyRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun FileComparisonDialog(
    result: FileComparisonResult,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("File Comparison") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${result.left.name} vs ${result.right.name}", fontWeight = FontWeight.SemiBold)
                PropertyRow("Left Size", Formatters.bytes(result.left.sizeBytes))
                PropertyRow("Right Size", Formatters.bytes(result.right.sizeBytes))
                PropertyRow("Identical Size", if (result.sameSize) "Yes" else "No (delta ${result.sizeDeltaBytes} B)")
                PropertyRow(
                    "SHA-256 Match",
                    when (result.sameChecksum) {
                        true -> "Exact Byte-for-Byte Match"
                        false -> "Different Contents"
                        null -> "Checksum unavailable"
                    }
                )
                result.leftSha256?.let { PropertyRow("Left SHA-256", it.take(24) + "...") }
                result.rightSha256?.let { PropertyRow("Right SHA-256", it.take(24) + "...") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun DuplicateFinderDialog(
    isScanning: Boolean,
    groups: List<DuplicateGroup>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Duplicate File Scan") },
        text = {
            if (isScanning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Scanning sizes and SHA-256 checksums...")
                }
            } else if (groups.isEmpty()) {
                Text("No duplicate files detected in this folder.")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { grp ->
                        Surface(
                            color = CharcoalCard,
                            border = BorderStroke(1.dp, CharcoalOutline),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(
                                    "${grp.files.size} copies · ${Formatters.bytes(grp.sizeBytes)} each",
                                    fontWeight = FontWeight.SemiBold,
                                    color = CyanSecondary
                                )
                                grp.files.forEach { f ->
                                    Text(f.path, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun CreateArchiveDialog(
    itemCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (name: String, format: ArchiveFormat, level: ArchiveCompressionLevel, password: String?) -> Unit
) {
    var archiveName by remember { mutableStateOf("archive_${System.currentTimeMillis() / 1000}") }
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var level by remember { mutableStateOf(ArchiveCompressionLevel.NORMAL) }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compress $itemCount item(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = archiveName,
                    onValueChange = { archiveName = it },
                    label = { Text("Archive name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Format", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = format == ArchiveFormat.ZIP,
                        onClick = { format = ArchiveFormat.ZIP },
                        label = { Text("ZIP (AES)") }
                    )
                    FilterChip(
                        selected = format == ArchiveFormat.SEVEN_Z,
                        onClick = { format = ArchiveFormat.SEVEN_Z },
                        label = { Text("7Z (LZMA2)") }
                    )
                }
                Text("Compression Level", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ArchiveCompressionLevel.FAST, ArchiveCompressionLevel.NORMAL, ArchiveCompressionLevel.MAXIMUM).forEach { lv ->
                        FilterChip(
                            selected = level == lv,
                            onClick = { level = lv },
                            label = { Text(lv.name.lowercase().replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
                if (format == ArchiveFormat.ZIP) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Optional password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(archiveName, format, level, password.takeIf { it.isNotEmpty() }) },
                enabled = archiveName.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ArchiveInspectorDialog(
    state: ArchiveInspectorState,
    currentDir: String,
    onToggleEntry: (String) -> Unit,
    onReloadWithPassword: (String) -> Unit,
    onVerifyIntegrity: (String?) -> Unit,
    onExtract: (destinationDir: String, selectedOnly: Boolean, password: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var customFolder by remember { mutableStateOf(PathUtils.join(currentDir, PathUtils.nameOf(state.archivePath).substringBeforeLast('.'))) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(PathUtils.nameOf(state.archivePath), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${state.format.label} · ${state.entries.size} entries", style = MaterialTheme.typography.labelSmall, color = CyanSecondary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.height(22.dp).width(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Inspecting archive...")
                    }
                }
                state.error?.let { err ->
                    Text(err, color = StatusError, style = MaterialTheme.typography.bodySmall)
                }
                state.verification?.let { ver ->
                    Text(
                        ver.message,
                        color = if (ver.valid) StatusSuccess else StatusError,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (state.needsPassword || state.format.supportsPassword) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password (if encrypted)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(onClick = { onReloadWithPassword(password) }) {
                            Text("Unlock")
                        }
                    }
                }
                if (state.entries.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(state.entries.take(200), key = { it.entryPath }) { entry ->
                            val selected = entry.entryPath in state.selectedEntries
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleEntry(entry.entryPath) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = selected, onCheckedChange = { onToggleEntry(entry.entryPath) })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.entryPath, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (entry.isDirectory) "Folder" else Formatters.bytes(entry.uncompressedSize),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = customFolder,
                        onValueChange = { customFolder = it },
                        label = { Text("Extract folder path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onVerifyIntegrity(password.takeIf { it.isNotEmpty() }) }) {
                    Text("Verify")
                }
                if (state.selectedEntries.isNotEmpty()) {
                    OutlinedButton(onClick = { onExtract(customFolder, true, password.takeIf { it.isNotEmpty() }) }) {
                        Text("Extract (${state.selectedEntries.size})")
                    }
                }
                Button(
                    onClick = { onExtract(currentDir, false, password.takeIf { it.isNotEmpty() }) },
                    enabled = state.entries.isNotEmpty()
                ) {
                    Text("Extract Here")
                }
            }
        },
        dismissButton = {
            Row {
                if (state.entries.isNotEmpty()) {
                    TextButton(onClick = { onExtract(customFolder, false, password.takeIf { it.isNotEmpty() }) }) {
                        Text("To Folder")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}
