package com.example.pocketmusepp

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pocketmuse.harness.StopSignal

/** Acquire once around the whole chat turn or converter call. Never hold during network transfer. */
internal class ComputeGate {
    private val mutex = Mutex()

    suspend fun <T> run(stop: StopSignal? = null, block: suspend () -> T): T = coroutineScope {
        val waiter = coroutineContext.job
        stop?.onCancel { waiter.cancel() }
        try {
            mutex.withLock {
                // Once admitted, the engine handles stop cooperatively and returns before unlock.
                stop?.onCancel(null)
                ensureActive()
                block()
            }
        } finally {
            stop?.onCancel(null)
        }
    }
}
