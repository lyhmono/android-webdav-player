package com.example.webdavplayer.ui

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Real LifecycleRegistry transitions on the JVM; no claim of device navigation or frame timing. */
class TabLifecycleOwnerTest {
    @Before
    fun useTestMainThread() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread() = true
        })
    }

    @After
    fun restoreExecutor() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun inactiveTabStopsWithoutDestroyingItsNavigationLifetime() {
        val owner = TabLifecycleOwner()
        val events = mutableListOf<Lifecycle.Event>()
        owner.lifecycle.addObserver(LifecycleEventObserver { _, event -> events += event })
        owner.update(Lifecycle.State.RESUMED, active = true)
        owner.update(Lifecycle.State.RESUMED, active = false)
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
        assertFalse(events.contains(Lifecycle.Event.ON_DESTROY))
        owner.update(Lifecycle.State.RESUMED, active = true)
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
    }

    @Test
    fun activeTabNeverExceedsHostLifecycle() {
        val owner = TabLifecycleOwner()
        owner.update(Lifecycle.State.RESUMED, active = true)
        owner.update(Lifecycle.State.STARTED, active = true)
        assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)
        owner.update(Lifecycle.State.CREATED, active = true)
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
        owner.update(Lifecycle.State.RESUMED, active = true)
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
    }

    @Test
    fun backgroundHostDoesNotActivateAnInactiveTab() {
        val owner = TabLifecycleOwner()
        owner.update(Lifecycle.State.STARTED, active = false)
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
        owner.update(Lifecycle.State.RESUMED, active = false)
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
    }

    @Test
    fun rootDisposalEndsLifetime() {
        val owner = TabLifecycleOwner()
        owner.update(Lifecycle.State.RESUMED, active = true)
        owner.destroy()
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
    }
}
