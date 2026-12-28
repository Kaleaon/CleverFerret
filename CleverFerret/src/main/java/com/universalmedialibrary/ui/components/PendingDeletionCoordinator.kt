package com.universalmedialibrary.ui.components

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Represents a single staged destructive action awaiting either Undo or permanent commit.
 */
data class PendingDeletion<K, T>(
    val token: Long,
    val key: K,
    val item: T
)

/**
 * Holds at most one in-memory pending deletion so UI can hide the target immediately
 * and defer permanent DAO/DataStore removal until the Undo snackbar dismisses or the
 * screen/ViewModel is cleared.
 */
class PendingDeletionCoordinator<K, T>(
    internal var flushScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private data class StagedEntry<K, T>(
        val pending: PendingDeletion<K, T>,
        val onCommit: suspend () -> Unit
    )

    private val lock = Any()
    private val nextToken = AtomicLong(1L)
    private var activeEntry: StagedEntry<K, T>? = null

    private val _pending = MutableStateFlow<PendingDeletion<K, T>?>(null)
    val pending: StateFlow<PendingDeletion<K, T>?> = _pending.asStateFlow()

    private val _hiddenKeys = MutableStateFlow<Set<K>>(emptySet())
    val hiddenKeys: StateFlow<Set<K>> = _hiddenKeys.asStateFlow()

    /**
     * Stages a new deletion. Any previously staged deletion is committed first so only
     * one Undo snackbar is active at a time and index-based stores stay consistent.
     */
    suspend fun stage(
        key: K,
        item: T,
        onCommit: suspend () -> Unit
    ): PendingDeletion<K, T> {
        val previous = claimActiveEntry()
        if (previous != null) {
            previous.onCommit()
        }

        val pendingDeletion = PendingDeletion(
            token = nextToken.getAndIncrement(),
            key = key,
            item = item
        )
        synchronized(lock) {
            activeEntry = StagedEntry(pending = pendingDeletion, onCommit = onCommit)
            _pending.value = pendingDeletion
            _hiddenKeys.value = setOf(key)
        }
        return pendingDeletion
    }

    /**
     * Cancels the active pending deletion if [token] matches, restoring visibility without committing.
     */
    fun undo(token: Long): Boolean {
        return synchronized(lock) {
            val current = activeEntry
            if (current != null && current.pending.token == token) {
                activeEntry = null
                _pending.value = null
                _hiddenKeys.value = emptySet()
                true
            } else {
                false
            }
        }
    }

    /**
     * Commits the active pending deletion if [token] matches. Safe to call multiple times;
     * the underlying commit action runs at most once.
     */
    suspend fun commit(token: Long): Boolean {
        val entry = synchronized(lock) {
            val current = activeEntry
            if (current != null && current.pending.token == token) {
                activeEntry = null
                _pending.value = null
                _hiddenKeys.value = emptySet()
                current
            } else {
                null
            }
        } ?: return false

        entry.onCommit()
        return true
    }

    /**
     * Cancels any active pending deletion without running its commit action.
     */
    fun cancelPending() {
        synchronized(lock) {
            activeEntry = null
            _pending.value = null
            _hiddenKeys.value = emptySet()
        }
    }

    /**
     * Flushes any active pending deletion on [flushScope], suitable for ViewModel.onCleared()
     * or navigation exits where viewModelScope may already be cancelling.
     */
    fun flushPending() {
        val entry = claimActiveEntry() ?: return
        flushScope.launch {
            entry.onCommit()
        }
    }

    /**
     * Suspends until any active pending deletion has been committed.
     */
    suspend fun flushPendingSuspend(): Boolean {
        val entry = claimActiveEntry() ?: return false
        entry.onCommit()
        return true
    }

    private fun claimActiveEntry(): StagedEntry<K, T>? {
        return synchronized(lock) {
            val current = activeEntry
            if (current != null) {
                activeEntry = null
                _pending.value = null
                _hiddenKeys.value = emptySet()
            }
            current
        }
    }
}
