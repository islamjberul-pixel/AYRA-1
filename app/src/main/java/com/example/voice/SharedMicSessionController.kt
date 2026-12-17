package com.example.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MicOwner {
    NONE,
    SPEECH_RECOGNIZER,
    AMBIENT_WAKE,
    VOICE_MESSAGE_RECORDER,
    VOICE_CLONE_RECORDER
}

/**
 * Single authoritative microphone ownership coordinator across SpeechRecognizer,
 * Ambient/Wake-word monitor, Chat Voice Message recorder, and Voice Clone recorder.
 * Prevents concurrent hardware capture (ERROR_AUDIO / ERROR_RECOGNIZER_BUSY)
 * and guarantees clean release hooks when ownership transfers.
 */
object SharedMicSessionController {

    private val mutex = Mutex()
    private val ownerLock = Any()
    private val _activeOwner = MutableStateFlow(MicOwner.NONE)
    val activeOwner: StateFlow<MicOwner> = _activeOwner.asStateFlow()

    private val releaseCallbacks = mutableMapOf<MicOwner, suspend () -> Unit>()

    fun registerReleaseHook(owner: MicOwner, onRelease: suspend () -> Unit) {
        if (owner == MicOwner.NONE) return
        synchronized(releaseCallbacks) {
            releaseCallbacks[owner] = onRelease
        }
    }

    suspend fun acquire(
        requester: MicOwner,
        preemptLowerPriority: Boolean = true
    ): Boolean = mutex.withLock {
        if (requester == MicOwner.NONE) return@withLock false
        val current = synchronized(ownerLock) { _activeOwner.value }
        if (current == requester) return@withLock true
        if (current != MicOwner.NONE) {
            if (!preemptLowerPriority && !canPreempt(requester, current)) {
                return@withLock false
            }
            val hook = synchronized(releaseCallbacks) { releaseCallbacks[current] }
            if (hook != null) {
                runCatching { hook.invoke() }
            }
        }
        synchronized(ownerLock) {
            _activeOwner.value = requester
        }
        true
    }

    suspend fun release(owner: MicOwner) = mutex.withLock {
        synchronized(ownerLock) {
            if (_activeOwner.value == owner) {
                _activeOwner.value = MicOwner.NONE
            }
        }
    }

    fun releaseImmediateIfOwner(owner: MicOwner) {
        synchronized(ownerLock) {
            if (_activeOwner.value == owner) {
                _activeOwner.value = MicOwner.NONE
            }
        }
    }

    fun isOwnedBy(owner: MicOwner): Boolean = synchronized(ownerLock) {
        _activeOwner.value == owner
    }

    fun canPreempt(requester: MicOwner, current: MicOwner): Boolean {
        return priorityOf(requester) >= priorityOf(current)
    }

    private fun priorityOf(owner: MicOwner): Int = when (owner) {
        MicOwner.NONE -> 0
        MicOwner.AMBIENT_WAKE -> 1
        MicOwner.SPEECH_RECOGNIZER -> 2
        MicOwner.VOICE_CLONE_RECORDER -> 3
        MicOwner.VOICE_MESSAGE_RECORDER -> 4
    }
}
