package com.example.feature.bookmarks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.Formatters
import com.example.core.common.PathUtils
import com.example.core.storage.BookmarkEntity
import com.example.core.storage.RecentFileEntity
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.VioletBright

@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntity>,
    recentFiles: List<RecentFileEntity>,
    viewModel: BookmarksViewModel,
    onOpenPath: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Bookmarks & Recent", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Pinned folders and recently accessed files",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { viewModel.addBookmark(PathUtils.ANDROID_DATA_DIR, "Android/data") }) {
                    Text("+ Pin Android/data")
                }
                TextButton(onClick = { viewModel.addBookmark(PathUtils.ANDROID_OBB_DIR, "Android/obb") }) {
                    Text("+ Pin Android/obb")
                }
            }
        }

        if (bookmarks.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CharcoalCard),
                    border = BorderStroke(1.dp, CharcoalOutline)
                ) {
                    Text(
                        "No bookmarks pinned yet. Tap the bookmark icon inside any folder to save it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                }
            }
        } else {
            items(bookmarks, key = { it.path }) { bm ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onOpenPath(bm.path) },
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalOutline)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Bookmark, contentDescription = null, tint = VioletBright)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(bm.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                bm.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { viewModel.removeBookmark(bm.path) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove bookmark")
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent Files", style = MaterialTheme.typography.titleLarge)
                if (recentFiles.isNotEmpty()) {
                    TextButton(onClick = viewModel::clearRecent) { Text("Clear") }
                }
            }
        }

        if (recentFiles.isEmpty()) {
            item {
                Text(
                    "Files you open or inspect will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(recentFiles, key = { it.path }) { rf ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable {
                            onOpenPath(PathUtils.parentOf(rf.path) ?: PathUtils.PRIMARY_STORAGE)
                        },
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalOutline)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.History, contentDescription = null, tint = CyanSecondary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rf.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${Formatters.bytes(rf.sizeBytes)} · ${Formatters.dateTime(rf.accessedAtMillis)}",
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
