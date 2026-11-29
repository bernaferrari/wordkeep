package com.bernaferrari.wordkeep.data.repository

/**
 * Native platforms serialize note mutations through the in-process mutex only. This guards
 * in-process concurrency; native sync tools and other processes do not participate in it.
 */
internal actual suspend fun <T> withPlatformNoteLock(block: suspend () -> T): T = block()
