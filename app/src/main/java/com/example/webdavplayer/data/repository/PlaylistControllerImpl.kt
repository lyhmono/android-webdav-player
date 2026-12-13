package com.example.webdavplayer.data.repository

import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.player.PlaylistController
import javax.inject.Inject
import javax.inject.Singleton

/** Playback identity survives removal until next/previous actually select another item. */
@Singleton
class PlaylistControllerImpl @Inject constructor() : PlaylistController {
    private var items: List<PlaylistItem> = emptyList()
    private var selected: PlaylistItem? = null
    // When selected is absent, this is the insertion gap before its surviving successor.
    private var successorIndex = 0
    private var mode = PlayMode.SEQUENTIAL

    @Synchronized
    override fun sync(items: List<PlaylistItem>) {
        val current = selected
        val oldIndex = this.items.indexOfFirst { it.id == current?.id }
        val newIndex = items.indexOfFirst { it.id == current?.id }
        if (current != null && newIndex < 0) {
            val oldSuccessors = this.items.drop(if (oldIndex >= 0) oldIndex + 1 else successorIndex)
            val successor = oldSuccessors.firstNotNullOfOrNull { old ->
                items.indexOfFirst { it.id == old.id }.takeIf { it >= 0 }
            }
            successorIndex = successor ?: (if (oldIndex >= 0) oldIndex else successorIndex).coerceIn(0, items.size)
        } else if (newIndex >= 0) {
            selected = items[newIndex]
            successorIndex = newIndex + 1
        }
        this.items = items.toList()
        if (items.isEmpty()) {
            selected = null
            successorIndex = 0
        }
    }

    @Synchronized
    override fun setMode(mode: PlayMode) { this.mode = mode }

    @Synchronized
    override fun getMode(): PlayMode = mode

    @Synchronized
    override fun current(): PlaylistItem? = selected

    @Synchronized
    override fun setCurrent(item: PlaylistItem) {
        selected = item
        val index = items.indexOfFirst { it.id == item.id }
        if (index >= 0) successorIndex = index + 1
    }

    @Synchronized
    override fun snapshot(): List<PlaylistItem> = items

    @Synchronized
    override fun next(): PlaylistItem? = select(forward = true)

    @Synchronized
    override fun previous(): PlaylistItem? = select(forward = false)

    @Synchronized
    override fun onItemEnded(): PlaylistItem? = select(forward = true)

    private fun select(forward: Boolean): PlaylistItem? {
        if (items.isEmpty()) return null
        val index = items.indexOfFirst { it.id == selected?.id }
        val candidate = if (forward) {
            if (index >= 0) index + 1 else if (selected == null) 0 else successorIndex
        } else {
            if (index >= 0) index - 1 else if (selected == null) 0 else successorIndex - 1
        }
        val target = when (mode) {
            PlayMode.SEQUENTIAL -> if (forward) candidate.takeIf { it in items.indices } else candidate.coerceIn(0, items.lastIndex)
            PlayMode.LOOP -> candidate.mod(items.size)
            PlayMode.SHUFFLE -> items.indices.filter { it != index }.ifEmpty { listOf(0) }.random()
        }
        selected = target?.let { items[it] }
        successorIndex = if (target != null) target + 1 else items.size
        return selected
    }
}
