package com.example.feature.adb

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeveloperMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.adb.AdbConnectionState
import com.example.core.adb.AdbStatusSnapshot
import com.example.feature.components.AdbStatePill
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.VioletBright

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdbWizardSheet(
    status: AdbStatusSnapshot,
    uiState: AdbUiState,
    viewModel: AdbViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    DisposableEffect(Unit) {
        viewModel.startDiscovery()
        onDispose { viewModel.stopDiscovery() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_adb_bridge_hero),
                contentDescription = "ADB Wireless Debugging Bridge",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(MaterialTheme.shapes.medium),
                contentScale = ContentScale.Crop
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wireless ADB Setup Wizard", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Connect XPLOR directly to local Wireless Debugging — no external apps needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AdbStatePill(state = status.state)
            }

            if (uiState.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            uiState.statusBanner?.let { msg ->
                Surface(
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.4f)),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }
            }

            status.lastError?.let { err ->
                Surface(
                    color = StatusError.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.4f)),
                    shape = MaterialTheme.shapes.small
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(err.title, fontWeight = FontWeight.SemiBold, color = StatusError)
                        Text(err.message, style = MaterialTheme.typography.bodySmall)
                        Text(err.suggestedAction, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Step 1-3: Developer Options & Wireless Debugging
            WizardStepCard(
                stepLabel = "Steps 1–3 · Enable Wireless Debugging",
                description = "Android 11+ requires explicit user authorization via Developer Options. Open Settings → Developer Options → enable Wireless Debugging, then use split-screen or picture-in-picture to view the pairing code."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            runCatching { context.startActivity(devIntent) }.onFailure {
                                context.startActivity(Intent(Settings.ACTION_SETTINGS))
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("wizard_open_dev_options")
                    ) {
                        Icon(Icons.Filled.DeveloperMode, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Developer Options")
                    }
                    OutlinedButton(
                        onClick = { viewModel.startDiscovery() },
                        modifier = Modifier.testTag("wizard_scan_nsd")
                    ) {
                        Icon(Icons.Filled.Radar, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan NSD")
                    }
                }
            }

            // Step 4-6: Pairing with Wireless Debugging
            WizardStepCard(
                stepLabel = "Steps 4–6 · Pair Device (First Time)",
                description = "Tap \"Pair device with pairing code\" inside Wireless Debugging. Enter the pairing port and 6-digit code shown on screen."
            ) {
                if (status.discoveredPairingServices.isNotEmpty()) {
                    Text("Discovered pairing endpoints:", style = MaterialTheme.typography.labelSmall, color = CyanSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        status.discoveredPairingServices.forEach { svc ->
                            AssistChip(
                                onClick = {
                                    viewModel.updateHost(svc.host)
                                    viewModel.updatePairingPort(svc.port.toString())
                                },
                                label = { Text("${svc.host}:${svc.port}") },
                                leadingIcon = { Icon(Icons.Filled.Wifi, null, modifier = Modifier.size(14.dp)) }
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = uiState.pairingPortInput,
                        onValueChange = viewModel::updatePairingPort,
                        label = { Text("Pairing Port") },
                        placeholder = { Text("37123") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("wizard_pairing_port_input")
                    )
                    OutlinedTextField(
                        value = uiState.pairingCodeInput,
                        onValueChange = viewModel::updatePairingCode,
                        label = { Text("6-Digit Code") },
                        placeholder = { Text("123456") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("wizard_pairing_code_input")
                    )
                }
                Button(
                    onClick = viewModel::pairAndConnect,
                    enabled = !uiState.isBusy,
                    modifier = Modifier.fillMaxWidth().testTag("wizard_pair_connect_button")
                ) {
                    Text("Pair & Authorize XPLOR")
                }
            }

            // Step 7-11: Discover & Connect
            WizardStepCard(
                stepLabel = "Steps 7–11 · Connect & Verify Shell",
                description = "Already paired? XPLOR discovers _adb-tls-connect._tcp automatically, connects over TLS, and verifies your shell UID and Android/data access."
            ) {
                if (status.discoveredConnectServices.isNotEmpty()) {
                    Text("Discovered local ADB connect ports:", style = MaterialTheme.typography.labelSmall, color = StatusSuccess)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        status.discoveredConnectServices.forEach { svc ->
                            AssistChip(
                                onClick = {
                                    viewModel.updateHost(svc.host)
                                    viewModel.updateConnectPort(svc.port.toString())
                                },
                                label = { Text("${svc.host}:${svc.port} (${svc.networkInterfaceName})") },
                                leadingIcon = { Icon(Icons.Filled.Link, null, modifier = Modifier.size(14.dp)) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = uiState.connectPortInput,
                    onValueChange = viewModel::updateConnectPort,
                    label = { Text("Connection Port (auto or manual)") },
                    placeholder = { Text("41234") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("wizard_connect_port_input")
                )
                Button(
                    onClick = viewModel::connect,
                    enabled = !uiState.isBusy,
                    modifier = Modifier.fillMaxWidth().testTag("wizard_connect_button")
                ) {
                    Text("Connect & Verify Shell")
                }
            }

            if (status.state == AdbConnectionState.SHELL_READY) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StatusSuccess.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.CheckCircle, null, tint = StatusSuccess)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Verified: ${status.shellUid}", fontWeight = FontWeight.SemiBold, color = StatusSuccess)
                            Text(
                                "Android/data: ${if (status.androidDataAccessible) "Ready" else "Restricted"} · Android/obb: ${if (status.androidObbAccessible) "Ready" else "Restricted"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun WizardStepCard(
    stepLabel: String,
    description: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = CharcoalCard),
        border = BorderStroke(1.dp, CharcoalOutline)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stepLabel, style = MaterialTheme.typography.titleMedium, color = VioletBright)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
