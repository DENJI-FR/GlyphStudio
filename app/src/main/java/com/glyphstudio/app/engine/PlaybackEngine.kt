package com.glyphstudio.app.engine

import com.glyphstudio.app.data.GlyphAnimation
import com.glyphstudio.app.glyph.GlyphController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Shared coroutine-based frame sequencer for the Animator, Quick Settings Tile, and Dashboard presets.
 * Supports live speed updates (40ms–1000ms), Loop, and Ping-Pong playback directions.
 */
class PlaybackEngine(
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) {
    private var job: Job? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _activeAnimationId = MutableStateFlow<String?>(null)
    val activeAnimationId: StateFlow<String?> = _activeAnimationId.asStateFlow()

    private val _currentFrameIndex = MutableStateFlow(0)
    val currentFrameIndex: StateFlow<Int> = _currentFrameIndex.asStateFlow()

    @Volatile
    private var currentAnimation: GlyphAnimation? = null

    fun play(animation: GlyphAnimation, startIndex: Int = 0) {
        val safeAnim = animation.normalized()
        currentAnimation = safeAnim
        _activeAnimationId.value = safeAnim.id

        job?.cancel()
        _isPlaying.value = true

        job = scope.launch {
            var idx = startIndex.coerceIn(0, safeAnim.frames.lastIndex)
            var direction = 1
            while (isActive) {
                val anim = currentAnimation ?: break
                if (anim.frames.isEmpty()) break
                if (idx > anim.frames.lastIndex) idx = anim.frames.lastIndex
                if (idx < 0) idx = 0

                _currentFrameIndex.value = idx
                glyphController.setChannels(anim.frames[idx].toFloatArray())

                delay(anim.frameDurationMs.coerceIn(40, 1000).toLong())

                if (anim.frames.size == 1) {
                    if (!anim.loop) break
                    continue
                }

                if (anim.pingPong) {
                    val next = idx + direction
                    if (next > anim.frames.lastIndex) {
                        if (!anim.loop && direction > 0 && idx == anim.frames.lastIndex) {
                            direction = -1
                            idx = anim.frames.lastIndex - 1
                        } else {
                            direction = -1
                            idx = (anim.frames.lastIndex - 1).coerceAtLeast(0)
                        }
                    } else if (next < 0) {
                        if (!anim.loop) break
                        direction = 1
                        idx = 1.coerceAtMost(anim.frames.lastIndex)
                    } else {
                        idx = next
                    }
                } else {
                    val next = idx + 1
                    if (next > anim.frames.lastIndex) {
                        if (!anim.loop) break
                        idx = 0
                    } else {
                        idx = next
                    }
                }
            }
            _isPlaying.value = false
        }
    }

    /**
     * Live-updates the active animation parameters (frame edits, duration, loop, ping-pong)
     * without interrupting playback cadence.
     */
    fun updateActive(animation: GlyphAnimation) {
        if (_activeAnimationId.value == animation.id) {
            currentAnimation = animation.normalized()
        }
    }

    fun stop(clearHardware: Boolean = false) {
        job?.cancel()
        job = null
        _isPlaying.value = false
        _activeAnimationId.value = null
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }
}
