package com.example.feature.bookmarks

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.XplorContainer
import com.example.core.storage.BookmarkEntity
import com.example.core.storage.RecentFileEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookmarksViewModel(
    application: Application,
    private val container: XplorContainer
) : AndroidViewModel(application) {
    val bookmarks: StateFlow<List<BookmarkEntity>> = container.bookmarkRepository.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val recentFiles: StateFlow<List<RecentFileEntity>> = container.recentFileRepository.recentFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun removeBookmark(path: String) {
        viewModelScope.launch { container.bookmarkRepository.remove(path) }
    }

    fun addBookmark(path: String, title: String) {
        viewModelScope.launch { container.bookmarkRepository.add(path, title, path) }
    }

    fun clearRecent() {
        viewModelScope.launch { container.recentFileRepository.clear() }
    }
}
