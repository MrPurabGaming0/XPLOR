package com.example.feature.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.adb.AdbConnectionState
import com.example.core.common.FileCategory
import com.example.core.common.PermissionLevel
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.IndigoTertiary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.VioletBright
import com.example.ui.theme.VioletPrimary

@Composable
fun PermissionBadgePill(
    level: PermissionLevel,
    modifier: Modifier = Modifier
) {
    val (label, tint, icon) = when (level) {
        PermissionLevel.NORMAL -> Triple("Normal access", StatusSuccess, Icons.Filled.VerifiedUser)
        PermissionLevel.SAF -> Triple("SAF access", CyanSecondary, Icons.Filled.Shield)
        PermissionLevel.ADB -> Triple("ADB access", VioletBright, Icons.Filled.Terminal)
        PermissionLevel.UNAVAILABLE -> Triple("Permission unavailable", StatusWarning, Icons.Filled.Lock)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun AdbStatePill(
    state: AdbConnectionState,
    modifier: Modifier = Modifier
) {
    val (label, color) = when (state) {
        AdbConnectionState.SHELL_READY -> "ADB Shell Ready" to StatusSuccess
        AdbConnectionState.CONNECTED -> "ADB Connected" to CyanSecondary
        AdbConnectionState.CONNECTING,
        AdbConnectionState.RECONNECTING -> "Connecting..." to StatusInfo
        AdbConnectionState.PAIRING -> "Pairing..." to VioletBright
        AdbConnectionState.WAITING_FOR_AUTHORIZATION -> "Awaiting Auth" to StatusWarning
        AdbConnectionState.ERROR -> "ADB Attention" to StatusError
        AdbConnectionState.DISCONNECTED -> "ADB Offline" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun FileCategoryIcon(
    category: FileCategory,
    isDirectory: Boolean,
    modifier: Modifier = Modifier
) {
    val (icon: ImageVector, tint: Color) = when {
        isDirectory -> Icons.Filled.Folder to VioletPrimary
        category == FileCategory.ARCHIVE -> Icons.Filled.Archive to StatusWarning
        category == FileCategory.APK -> Icons.Filled.Android to StatusSuccess
        category == FileCategory.IMAGE -> Icons.Filled.Image to CyanSecondary
        category == FileCategory.VIDEO -> Icons.Filled.VideoFile to IndigoTertiary
        category == FileCategory.AUDIO -> Icons.Filled.AudioFile to Color(0xFFF472B6)
        category == FileCategory.DOCUMENT -> Icons.Filled.Description to StatusInfo
        category == FileCategory.CODE -> Icons.Filled.Code to VioletBright
        category == FileCategory.BINARY -> Icons.Filled.Memory to Color(0xFFFB923C)
        category == FileCategory.SYMLINK -> Icons.Filled.Link to CyanSecondary
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = category.name,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
