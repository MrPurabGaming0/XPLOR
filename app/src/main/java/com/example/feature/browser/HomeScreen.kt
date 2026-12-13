package com.example.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.adb.AdbStatusSnapshot
import com.example.core.common.Formatters
import com.example.core.common.QuickAccessId
import com.example.core.common.QuickAccessLocation
import com.example.core.common.StorageOverview
import com.example.core.storage.RecentFileEntity
import com.example.feature.components.AdbStatePill
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.VioletBright
import com.example.ui.theme.VioletDeep
import com.example.ui.theme.VioletPrimary

@Composable
fun HomeScreen(
    storageOverview: StorageOverview,
    hasNormalPermission: Boolean,
    adbStatus: AdbStatusSnapshot,
    quickAccess: List<QuickAccessLocation>,
    recentFiles: List<RecentFileEntity>,
    onRequestStoragePermission: () -> Unit,
    onOpenPath: (String, Boolean) -> Unit,
    onOpenBookmarksTab: () -> Unit,
    onOpenAdbWizard: () -> Unit,
    onOpenAdbSettings: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "XPLOR",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "System & Restricted Storage Manager",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenAdbSettings)
                        .testTag("home_adb_status_pill"),
                    color = Color.Transparent
                ) {
                    AdbStatePill(state = adbStatus.state)
                }
            }
        }

        if (!hasNormalPermission) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.12f)),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.4f)),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = "Storage permission required",
                            tint = StatusWarning,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Grant Storage Access",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Allow All Files Access so XPLOR can manage Downloads, Documents, and archives.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onRequestStoragePermission,
                            modifier = Modifier.testTag("grant_storage_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = StatusWarning, contentColor = Color.Black)
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }
        }

        // Storage capacity hero card
        item {
            val fraction = if (storageOverview.totalBytes > 0) {
                (storageOverview.usedBytes.toFloat() / storageOverview.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else 0f
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = CharcoalElevated),
                border = BorderStroke(1.dp, CharcoalOutline)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(VioletDeep.copy(alpha = 0.35f), CharcoalElevated)
                            )
                        )
                        .clickable { onOpenPath(storageOverview.primaryRootPath, false) }
                        .padding(18.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.SdStorage,
                                    contentDescription = "Internal storage",
                                    tint = VioletBright,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Internal Storage",
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                            Text(
                                text = "${(fraction * 100).toInt()}% used",
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = VioletPrimary,
                            trackColor = CharcoalCard
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${Formatters.bytes(storageOverview.usedBytes)} used",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${Formatters.bytes(storageOverview.freeBytes)} free of ${Formatters.bytes(storageOverview.totalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // ADB Wireless Bridge card
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                border = BorderStroke(
                    1.dp,
                    if (adbStatus.isReadyForRestrictedFiles) VioletPrimary.copy(alpha = 0.55f) else CharcoalOutline
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(VioletPrimary.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = "ADB Bridge",
                                    tint = VioletBright
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Integrated ADB Bridge",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = if (adbStatus.isReadyForRestrictedFiles) {
                                        "${adbStatus.shellUid} · Android/data & obb unlocked"
                                    } else {
                                        "Unlock Android/data & Android/obb without external apps"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onOpenAdbWizard,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_adb_wizard_button")
                        ) {
                            Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (adbStatus.isReadyForRestrictedFiles) "Manage Bridge" else "Setup ADB Access")
                        }
                        if (adbStatus.isReadyForRestrictedFiles) {
                            FilledTonalButton(
                                onClick = { onOpenPath("/storage/emulated/0/Android/data", false) },
                                modifier = Modifier.testTag("home_open_android_data_button")
                            ) {
                                Text("Android/data")
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Quick Access",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        // 2-column Quick Access Grid
        val rows = quickAccess.chunked(2)
        items(rows) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pair.forEach { loc ->
                    QuickAccessTile(
                        location = loc,
                        adbReady = adbStatus.isReadyForRestrictedFiles,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            when (loc.id) {
                                QuickAccessId.BOOKMARKS -> onOpenBookmarksTab()
                                QuickAccessId.ARCHIVES -> onOpenPath(loc.path, true)
                                QuickAccessId.RECENT_FILES -> onOpenBookmarksTab()
                                else -> onOpenPath(loc.path, false)
                            }
                        }
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        if (recentFiles.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Recent Files",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recentFiles.take(10), key = { it.path }) { item ->
                        Surface(
                            modifier = Modifier
                                .width(190.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    val target = item.path.substringBeforeLast('/', "/storage/emulated/0")
                                    onOpenPath(target, false)
                                },
                            color = CharcoalCard,
                            border = BorderStroke(1.dp, CharcoalOutline)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = item.name,
                                    tint = CyanSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = Formatters.bytes(item.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAccessTile(
    location: QuickAccessLocation,
    adbReady: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val (icon: ImageVector, accent: Color) = when (location.id) {
        QuickAccessId.INTERNAL_STORAGE -> Icons.Filled.SdStorage to VioletPrimary
        QuickAccessId.ANDROID_ROOT -> Icons.Filled.PhoneAndroid to CyanSecondary
        QuickAccessId.ANDROID_DATA -> Icons.Filled.FolderSpecial to if (adbReady) VioletBright else StatusWarning
        QuickAccessId.ANDROID_OBB -> Icons.Filled.FolderSpecial to if (adbReady) CyanSecondary else StatusWarning
        QuickAccessId.DOWNLOADS -> Icons.Filled.Download to Color(0xFF34D399)
        QuickAccessId.DOCUMENTS -> Icons.Filled.Description to Color(0xFF60A5FA)
        QuickAccessId.PICTURES -> Icons.Filled.Image to Color(0xFFF472B6)
        QuickAccessId.VIDEOS -> Icons.Filled.Videocam to Color(0xFF818CF8)
        QuickAccessId.MUSIC -> Icons.Filled.MusicNote to Color(0xFFFB7185)
        QuickAccessId.ARCHIVES -> Icons.Filled.Archive to StatusWarning
        QuickAccessId.RECENT_FILES -> Icons.Filled.History to CyanSecondary
        QuickAccessId.BOOKMARKS -> Icons.Filled.Bookmarks to VioletBright
    }

    Card(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("quick_access_${location.id.name.lowercase()}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = CharcoalCard),
        border = BorderStroke(
            1.dp,
            if (location.isRestricted) accent.copy(alpha = 0.35f) else CharcoalOutline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = location.title, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = location.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = location.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
