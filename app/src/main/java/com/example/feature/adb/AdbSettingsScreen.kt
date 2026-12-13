package com.example.feature.adb

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.adb.AdbConnectionState
import com.example.core.adb.AdbDiagnosticLogEntry
import com.example.core.adb.AdbStatusSnapshot
import com.example.core.adb.DiagnosticLevel
import com.example.core.common.Formatters
import com.example.core.storage.AdbMetadataState
import com.example.feature.components.AdbStatePill
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.VioletBright

@Composable
fun AdbSettingsScreen(
    status: AdbStatusSnapshot,
    uiState: AdbUiState,
    metadata: AdbMetadataState,
    logs: List<AdbDiagnosticLogEntry>,
    viewModel: AdbViewModel,
    onOpenWizard: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("ADB Bridge & Diagnostics", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Self-contained Wireless Debugging engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AdbStatePill(state = status.state)
            }
        }

        item {
            Image(
                painter = painterResource(id = R.drawable.img_adb_bridge_hero),
                contentDescription = "ADB Bridge artwork",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(MaterialTheme.shapes.large),
                contentScale = ContentScale.Crop
            )
        }

        uiState.statusBanner?.let { banner ->
            item {
                Surface(
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.4f)),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }
            }
        }

        // Live telemetry card
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                border = BorderStroke(1.dp, CharcoalOutline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Connection Telemetry", style = MaterialTheme.typography.titleMedium, color = VioletBright)
                    TelemetryRow("ADB Status", status.state.name)
                    TelemetryRow("Authorization", if (status.isPaired) "Paired (RSA Key Stored)" else "Not paired yet")
                    TelemetryRow("Shell UID", status.shellUid.ifEmpty { "Not verified" })
                    TelemetryRow(
                        "Endpoint",
                        if (status.endpointPort > 0) "${status.endpointHost}:${status.endpointPort}" else "Auto via NSD"
                    )
                    TelemetryRow("Device Android", status.androidVersion)
                    TelemetryRow(
                        "Restricted Access",
                        "Android/data: ${if (status.androidDataAccessible) "Accessible" else "Locked"} · Android/obb: ${if (status.androidObbAccessible) "Accessible" else "Locked"}"
                    )
                    TelemetryRow(
                        "Last Connected",
                        if (status.lastConnectedMillis > 0) Formatters.dateTime(status.lastConnectedMillis) else "Never"
                    )
                    status.nativeCapability?.let { cap ->
                        TelemetryRow("Engine Mode", cap.engineModeLabel)
                        TelemetryRow("Device ABIs", cap.supportedAbis.joinToString(", "))
                    }
                }
            }
        }

        // Action controls
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                border = BorderStroke(1.dp, CharcoalOutline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Connection Controls", style = MaterialTheme.typography.titleMedium, color = VioletBright)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (status.state != AdbConnectionState.SHELL_READY) {
                            Button(
                                onClick = viewModel::connect,
                                enabled = !uiState.isBusy,
                                modifier = Modifier.weight(1f).testTag("adb_settings_connect")
                            ) {
                                Icon(Icons.Filled.Link, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Connect")
                            }
                        } else {
                            OutlinedButton(
                                onClick = viewModel::disconnect,
                                modifier = Modifier.weight(1f).testTag("adb_settings_disconnect")
                            ) {
                                Icon(Icons.Filled.LinkOff, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Disconnect")
                            }
                        }
                        OutlinedButton(
                            onClick = viewModel::reconnect,
                            enabled = !uiState.isBusy,
                            modifier = Modifier.weight(1f).testTag("adb_settings_reconnect")
                        ) {
                            Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reconnect")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenWizard,
                            modifier = Modifier.weight(1f).testTag("adb_settings_pair_again")
                        ) {
                            Icon(Icons.Filled.QrCode2, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pair Wizard")
                        }
                        OutlinedButton(
                            onClick = viewModel::runDiagnostics,
                            enabled = !uiState.isBusy,
                            modifier = Modifier.weight(1f).testTag("adb_settings_diagnostics")
                        ) {
                            Icon(Icons.Filled.BugReport, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Diagnostics")
                        }
                    }

                    OutlinedButton(
                        onClick = viewModel::resetKeysAndMetadata,
                        modifier = Modifier.fillMaxWidth().testTag("adb_settings_reset")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, null, modifier = Modifier.size(16.dp), tint = StatusError)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear Stored Pairing Metadata & Reset Keys", color = StatusError)
                    }
                }
            }
        }

        // Background behavior
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                border = BorderStroke(1.dp, CharcoalOutline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Background Behavior", style = MaterialTheme.typography.titleMedium, color = VioletBright)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Persistent Foreground Notification", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Keep ADB bridge alive with a dataSync foreground notification while switching apps.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = metadata.keepForegroundService,
                            onCheckedChange = viewModel::setKeepForegroundService,
                            modifier = Modifier.testTag("adb_fgs_switch")
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Reconnect After Port Refresh", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Note: After device reboot, Android requires re-enabling Wireless Debugging.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = metadata.autoReconnectOnResume,
                            onCheckedChange = viewModel::setAutoReconnect
                        )
                    }
                }
            }
        }

        // Redacted Diagnostics Log
        item {
            Text("Diagnostics Log (Pairing codes redacted)", style = MaterialTheme.typography.titleMedium)
        }
        if (logs.isEmpty()) {
            item {
                Text(
                    "No ADB events logged yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(logs.take(40)) { entry ->
                val color = when (entry.level) {
                    DiagnosticLevel.INFO -> StatusSuccess
                    DiagnosticLevel.WARN -> StatusWarning
                    DiagnosticLevel.ERROR -> StatusError
                }
                Surface(
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalOutline),
                    shape = MaterialTheme.shapes.small
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("[${entry.tag}]", style = MaterialTheme.typography.labelMedium, color = color)
                            Text(
                                Formatters.dateTime(entry.timestampMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(entry.message, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}
