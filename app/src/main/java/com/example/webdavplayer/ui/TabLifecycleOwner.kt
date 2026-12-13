package com.example.webdavplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

/** Keeps background tab navigation and foreground-only collectors stopped without losing their stacks. */
internal class TabLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle = registry

    init {
        registry.currentState = Lifecycle.State.CREATED
    }

    fun update(hostState: Lifecycle.State, active: Boolean) {
        registry.currentState = when {
            hostState == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
            !active -> minOf(hostState, Lifecycle.State.CREATED)
            else -> hostState
        }
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

@Composable
internal fun rememberTabLifecycleOwner(active: Boolean): LifecycleOwner {
    val host = LocalLifecycleOwner.current
    val owner = remember(host) { TabLifecycleOwner() }
    DisposableEffect(host, owner, active) {
        val observer = LifecycleEventObserver { _, _ -> owner.update(host.lifecycle.currentState, active) }
        host.lifecycle.addObserver(observer)
        owner.update(host.lifecycle.currentState, active)
        onDispose { host.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(owner) {
        onDispose { owner.destroy() }
    }
    return owner
}
