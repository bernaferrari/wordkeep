package com.bernaferrari.wordkeep.domain.repository

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Single

@Single
class MetadataReconciliationState {
    private val mutex = Mutex()
    private val dirtyPaths = mutableSetOf<String>()
    private var fullScanNeeded = false

    suspend fun markDirty(path: String) {
        mutex.withLock {
            dirtyPaths += path
        }
    }

    suspend fun markFullScanNeeded() {
        mutex.withLock {
            fullScanNeeded = true
        }
    }

    suspend fun snapshot(): ReconciliationSnapshot = mutex.withLock {
        ReconciliationSnapshot(
            dirtyPaths = dirtyPaths.toSet(),
            fullScanNeeded = fullScanNeeded,
        )
    }

    suspend fun clear(reconciledPaths: Set<String>, clearedFullScan: Boolean) {
        mutex.withLock {
            dirtyPaths -= reconciledPaths
            if (clearedFullScan) fullScanNeeded = false
        }
    }
}

data class ReconciliationSnapshot(
    val dirtyPaths: Set<String>,
    val fullScanNeeded: Boolean,
) {
    val hasPendingWork: Boolean get() = fullScanNeeded || dirtyPaths.isNotEmpty()
}
