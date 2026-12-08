package com.mynote.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mynote.app.data.db.NoteSortMode
import com.mynote.app.data.repository.NoteRepository
import com.mynote.app.data.settings.DarkMode
import com.mynote.app.data.settings.NoteSortStore
import com.mynote.app.data.settings.ThemeSettings
import com.mynote.app.data.settings.ThemeSettingsStore
import com.mynote.app.data.settings.TrashRetentionStore
import kotlinx.coroutines.flow.StateFlow

class SettingsViewModel(
    private val store: ThemeSettingsStore,
    private val sortStore: NoteSortStore,
    private val trashStore: TrashRetentionStore,
    private val repository: NoteRepository
) : ViewModel() {

    val settings: StateFlow<ThemeSettings> = store.settings

    /** 通用分区：列表默认排序（读写 NoteSortStore）。 */
    val defaultSort: StateFlow<NoteSortMode> = sortStore.mode

    /** 通用分区：回收站保留期（天）。 */
    val retentionDays: StateFlow<Int> = trashStore.retentionDays

    fun setDarkMode(mode: DarkMode) = store.setDarkMode(mode)

    fun setDynamicColor(enabled: Boolean) = store.setDynamicColor(enabled)

    fun setThemeColorIndex(index: Int) = store.setThemeColorIndex(index)

    fun setDefaultSort(mode: NoteSortMode) = sortStore.setMode(mode)

    fun setRetentionDays(days: Int) = trashStore.setRetentionDays(days)

    /**
     * 条目 72：估算把保留期改为 [days] 后会被**立即永久删除**的回收站条数。
     * 设置页据此在缩短保留期前弹确认框，而不是让用户下次启动时才发现笔记没了。
     */
    suspend fun expiringCount(days: Int): Int =
        repository.countExpiredDeletedNotes(ttlMs = TrashRetentionStore.ttlMs(days))

    /**
     * 条目 72：应用新的保留期，并按新保留期立即清理已超期笔记（物理删除 + 图片 GC），返回清理条数。
     * 延长保留期时不会有超期项，返回 0。
     */
    suspend fun applyRetentionDays(days: Int): Int {
        trashStore.setRetentionDays(days)
        return repository.purgeExpiredDeletedNotes(ttlMs = TrashRetentionStore.ttlMs(days))
    }

    companion object {
        fun factory(
            store: ThemeSettingsStore,
            sortStore: NoteSortStore,
            trashStore: TrashRetentionStore,
            repository: NoteRepository
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(store, sortStore, trashStore, repository)
            }
        }
    }
}
