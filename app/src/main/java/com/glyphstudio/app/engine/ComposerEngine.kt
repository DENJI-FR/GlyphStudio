package com.glyphstudio.app.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import com.glyphstudio.app.data.ComposerHit
import com.glyphstudio.app.data.ComposerSequence
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Audio-synced ringtone/track player & live tap/drag-to-record 36-pixel sequencer engine.
 *
 * - Loads audio from SAF `OpenDocument` URIs or `RingtoneManager` URIs.
 * - Extracts a lightweight normalized peak waveform on `Dispatchers.IO` via `MediaExtractor` + `MediaCodec`.
 * - Plays back at `0.5x` slow-mo or `1.0x` normal speed using `MediaPlayer` + `PlaybackParams`.
 * - Records every press, hold duration, brightness, and release with exact millisecond timestamps
 *   from `mediaPlayer.currentPosition` (or a virtual elapsed clock if no audio file is attached).
 * - Lights up the physical Glyph LEDs live while recording AND replays saved sequences synced to audio.
 */
class ComposerEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) {
    private val appContext = context.applicationContext

    private var mediaPlayer: MediaPlayer? = null
    private var tickJob: Job? = null
    private var waveformJob: Job? = null

    private var virtualClockStartElapsed = 0L
    private var virtualBasePositionMs = 0L

    // Active finger holds mapped by segment index -> (hitId, startMs, brightness)
    private val activeHolds = LinkedHashMap<Int, ActiveHold>()
    private val hitUndoStack = ArrayDeque<String>()

    private data class ActiveHold(
        val id: String,
        val startMs: Long,
        val brightness: Float
    )

    private val _sequence = MutableStateFlow(
        ComposerSequence(
            name = "New Ringtone Sequence",
            audioUri = null,
            audioName = "No Audio Loaded",
            durationMs = 10_000L,
            hits = emptyList()
        )
    )
    val sequence: StateFlow<ComposerSequence> = _sequence.asStateFlow()

    private val _waveform = MutableStateFlow(FloatArray(WAVEFORM_BINS) { 0.12f })
    val waveform: StateFlow<FloatArray> = _waveform.asStateFlow()

    private val _isLoadingWaveform = MutableStateFlow(false)
    val isLoadingWaveform: StateFlow<Boolean> = _isLoadingWaveform.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isLooping = MutableStateFlow(true)
    val isLooping: StateFlow<Boolean> = _isLooping.asStateFlow()

    private val _overdubEnabled = MutableStateFlow(true)
    val overdubEnabled: StateFlow<Boolean> = _overdubEnabled.asStateFlow()

    private val _eraseMode = MutableStateFlow(false)
    val eraseMode: StateFlow<Boolean> = _eraseMode.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _brushBrightness = MutableStateFlow(1.0f)
    val brushBrightness: StateFlow<Float> = _brushBrightness.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun setSequenceName(name: String) {
        _sequence.value = _sequence.value.copy(name = name)
    }

    fun setLooping(enabled: Boolean) {
        _isLooping.value = enabled
        runCatching { mediaPlayer?.isLooping = enabled }
    }

    fun setOverdub(enabled: Boolean) {
        _overdubEnabled.value = enabled
    }

    fun setEraseMode(enabled: Boolean) {
        _eraseMode.value = enabled
    }

    fun setBrushBrightness(brightness: Float) {
        _brushBrightness.value = brightness.coerceIn(0.1f, 1f)
    }

    fun setPlaybackSpeed(speed: Float) {
        val target = if (speed < 0.75f) 0.5f else 1.0f
        _playbackSpeed.value = target
        applyMediaSpeed(target)
    }

    fun loadAudio(uri: Uri, explicitName: String? = null) {
        stop(clearHardware = false)
        val displayName = explicitName ?: queryDisplayName(uri) ?: "Audio Track"
        val prepared = prepareMediaPlayer(uri)
        val duration = if (prepared != null) {
            prepared.duration.toLong().coerceAtLeast(1_000L)
        } else {
            _sequence.value.durationMs.coerceAtLeast(1_000L)
        }
        _sequence.value = _sequence.value.copy(
            audioUri = uri.toString(),
            audioName = displayName,
            durationMs = duration
        )
        _positionMs.value = 0L
        virtualBasePositionMs = 0L
        _statusMessage.value = if (prepared != null) {
            "Loaded: $displayName (${formatDuration(duration)})"
        } else {
            "Could not open audio file"
        }
        extractWaveformAsync(uri)
    }

    fun loadSequence(seq: ComposerSequence, autoPlay: Boolean = false) {
        stop(clearHardware = false)
        val safe = seq.normalized()
        _sequence.value = safe
        hitUndoStack.clear()
        safe.hits.forEach { hitUndoStack.addLast(it.id) }
        _positionMs.value = 0L
        virtualBasePositionMs = 0L

        val uriStr = safe.audioUri
        if (!uriStr.isNullOrBlank()) {
            val uri = Uri.parse(uriStr)
            val player = prepareMediaPlayer(uri)
            if (player != null) {
                val dur = player.duration.toLong().coerceAtLeast(safe.durationMs)
                _sequence.value = safe.copy(durationMs = dur)
                extractWaveformAsync(uri)
                _statusMessage.value = "Loaded \"${safe.name}\" (${safe.hits.size} hits)"
            } else {
                _waveform.value = FloatArray(WAVEFORM_BINS) { 0.14f }
                _statusMessage.value = "Audio unavailable — using synced clock (${safe.hits.size} hits)"
            }
        } else {
            _waveform.value = FloatArray(WAVEFORM_BINS) { 0.14f }
            _statusMessage.value = "Loaded \"${safe.name}\" (${safe.hits.size} hits)"
        }

        if (autoPlay) {
            play(record = false)
        }
    }

    fun clearHits() {
        flushActiveHolds()
        hitUndoStack.clear()
        _sequence.value = _sequence.value.copy(hits = emptyList())
        _statusMessage.value = "Cleared all recorded hits"
        pushRenderedFrameAt(_positionMs.value)
    }

    fun undoLastHit() {
        val lastId = hitUndoStack.removeLastOrNull() ?: run {
            val existing = _sequence.value.hits
            if (existing.isEmpty()) return
            val updated = existing.dropLast(1)
            _sequence.value = _sequence.value.copy(hits = updated)
            pushRenderedFrameAt(_positionMs.value)
            _statusMessage.value = "Undid last hit"
            return
        }
        val updated = _sequence.value.hits.filterNot { it.id == lastId }
        _sequence.value = _sequence.value.copy(hits = updated)
        pushRenderedFrameAt(_positionMs.value)
        _statusMessage.value = "Undid last hit (${updated.size} left)"
    }

    fun play(record: Boolean = false) {
        if (record && !_overdubEnabled.value) {
            // Fresh take replaces previous recorded hits when Overdub is OFF.
            _sequence.value = _sequence.value.copy(hits = emptyList())
            hitUndoStack.clear()
        }
        _isRecording.value = record
        if (record) _eraseMode.value = false

        val mp = mediaPlayer
        if (mp != null) {
            try {
                if (_positionMs.value >= _sequence.value.durationMs - 50L) {
                    mp.seekTo(0)
                    _positionMs.value = 0L
                } else {
                    mp.seekTo(_positionMs.value.toInt().coerceIn(0, mp.duration.coerceAtLeast(1)))
                }
                mp.isLooping = _isLooping.value
                applyMediaSpeed(_playbackSpeed.value)
                mp.start()
            } catch (t: Throwable) {
                Log.w(TAG, "MediaPlayer start failed; using virtual clock", t)
                startVirtualClock(_positionMs.value)
            }
        } else {
            startVirtualClock(_positionMs.value)
        }

        _isPlaying.value = true
        _statusMessage.value = when {
            record && _overdubEnabled.value -> "● REC (OVERDUB) — tap or drag pixels"
            record -> "● REC (REPLACE) — tap or drag pixels"
            else -> "Playing synced sequence (${_playbackSpeed.value}x)"
        }
        startTickLoop()
    }

    fun pause() {
        flushActiveHolds()
        _isRecording.value = false
        _isPlaying.value = false
        tickJob?.cancel()
        tickJob = null
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) {
                    _positionMs.value = mp.currentPosition.toLong()
                    mp.pause()
                }
            }
        }
        virtualBasePositionMs = _positionMs.value
    }

    fun stop(clearHardware: Boolean = true) {
        flushActiveHolds()
        _isRecording.value = false
        _isPlaying.value = false
        tickJob?.cancel()
        tickJob = null
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.pause()
                mp.seekTo(0)
            }
        }
        _positionMs.value = 0L
        virtualBasePositionMs = 0L
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun release() {
        stop(clearHardware = false)
        waveformJob?.cancel()
        waveformJob = null
        releaseMediaPlayer()
    }

    fun seekTo(targetMs: Long) {
        val clamped = targetMs.coerceIn(0L, _sequence.value.durationMs.coerceAtLeast(1L))
        _positionMs.value = clamped
        virtualBasePositionMs = clamped
        virtualClockStartElapsed = SystemClock.elapsedRealtime()
        mediaPlayer?.let { mp ->
            runCatching { mp.seekTo(clamped.toInt()) }
        }
        pushRenderedFrameAt(clamped)
    }

    /**
     * Called when the user presses down on a segment of the curved Glyph ring canvas.
     */
    fun onSegmentPressStart(channelIndex: Int) {
        if (channelIndex !in 0 until GlyphMapping.CHANNEL_COUNT) return
        val nowMs = currentPlaybackPositionMs()

        if (_eraseMode.value) {
            eraseHitsNear(channelIndex, nowMs)
            return
        }

        if (_isRecording.value) {
            val id = UUID.randomUUID().toString()
            activeHolds[channelIndex] = ActiveHold(
                id = id,
                startMs = nowMs,
                brightness = _brushBrightness.value
            )
            pushRenderedFrameAt(nowMs)
        } else {
            // Instant live monitor preview even when not recording.
            activeHolds[channelIndex] = ActiveHold(
                id = "preview_$channelIndex",
                startMs = nowMs,
                brightness = _brushBrightness.value
            )
            pushRenderedFrameAt(nowMs)
        }
    }

    /**
     * Called when dragging from [previousChannel] to [newChannel] while finger remains down.
     * Commits the hold duration of [previousChannel] and immediately starts [newChannel].
     */
    fun onSegmentPressMove(previousChannel: Int?, newChannel: Int) {
        if (newChannel !in 0 until GlyphMapping.CHANNEL_COUNT) return
        if (previousChannel == newChannel) return
        if (previousChannel != null) {
            onSegmentPressEnd(previousChannel)
        }
        onSegmentPressStart(newChannel)
    }

    /**
     * Called when the user releases a segment (or moves off it while dragging).
     */
    fun onSegmentPressEnd(channelIndex: Int) {
        val hold = activeHolds.remove(channelIndex) ?: return
        val nowMs = currentPlaybackPositionMs()
        if (_isRecording.value && !hold.id.startsWith("preview_")) {
            val duration = if (nowMs >= hold.startMs) {
                max(nowMs - hold.startMs, MIN_HIT_DURATION_MS)
            } else {
                // Wrapped around loop boundary cleanly.
                MIN_HIT_DURATION_MS
            }
            val newHit = ComposerHit(
                id = hold.id,
                channelIndex = channelIndex,
                startMs = hold.startMs,
                durationMs = duration,
                brightness = hold.brightness
            )
            val nextHits = (_sequence.value.hits + newHit).sortedBy { it.startMs }
            hitUndoStack.addLast(newHit.id)
            _sequence.value = _sequence.value.copy(hits = nextHits)
        }
        pushRenderedFrameAt(nowMs)
    }

    fun newEmptySequence(name: String = "New Ringtone Sequence") {
        stop(clearHardware = true)
        hitUndoStack.clear()
        _sequence.value = ComposerSequence(
            name = name,
            audioUri = null,
            audioName = "No Audio Loaded",
            durationMs = 10_000L,
            hits = emptyList()
        )
        _waveform.value = FloatArray(WAVEFORM_BINS) { 0.12f }
        _statusMessage.value = "Created blank sequence"
    }

    fun resetToDefaults() {
        stop(clearHardware = true)
        waveformJob?.cancel()
        waveformJob = null
        _isLoadingWaveform.value = false
        releaseMediaPlayer()
        _isLooping.value = true
        _overdubEnabled.value = true
        _eraseMode.value = false
        _playbackSpeed.value = 1.0f
        _brushBrightness.value = 1.0f
        hitUndoStack.clear()
        _sequence.value = ComposerSequence(
            name = "New Ringtone Sequence",
            audioUri = null,
            audioName = "No Audio Loaded",
            durationMs = 10_000L,
            hits = emptyList()
        )
        _waveform.value = FloatArray(WAVEFORM_BINS) { 0.12f }
        _statusMessage.value = "Reset to original settings"
    }

    private fun eraseHitsNear(channelIndex: Int, posMs: Long) {
        val windowMs = 280L
        val before = _sequence.value.hits
        val after = before.filterNot { hit ->
            hit.channelIndex == channelIndex &&
                posMs in (hit.startMs - windowMs)..(hit.endMs + windowMs)
        }
        if (after.size != before.size) {
            _sequence.value = _sequence.value.copy(hits = after)
            _statusMessage.value = "Erased ${before.size - after.size} hit(s) on ${GlyphMapping.labelOf(channelIndex)}"
            pushRenderedFrameAt(posMs)
        }
    }

    private fun flushActiveHolds() {
        val keys = activeHolds.keys.toList()
        keys.forEach { onSegmentPressEnd(it) }
    }

    private fun startVirtualClock(startMs: Long) {
        virtualBasePositionMs = startMs
        virtualClockStartElapsed = SystemClock.elapsedRealtime()
    }

    private fun currentPlaybackPositionMs(): Long {
        val mp = mediaPlayer
        if (_isPlaying.value && mp != null) {
            return runCatching { mp.currentPosition.toLong() }.getOrElse { _positionMs.value }
        }
        if (_isPlaying.value) {
            val elapsed = ((SystemClock.elapsedRealtime() - virtualClockStartElapsed) * _playbackSpeed.value).toLong()
            val dur = _sequence.value.durationMs.coerceAtLeast(1L)
            val raw = virtualBasePositionMs + elapsed
            return if (_isLooping.value) raw % dur else min(raw, dur)
        }
        return _positionMs.value
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive && _isPlaying.value) {
                val mp = mediaPlayer
                val dur = _sequence.value.durationMs.coerceAtLeast(1L)
                val pos = if (mp != null) {
                    val p = runCatching { mp.currentPosition.toLong() }.getOrDefault(_positionMs.value)
                    val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                    if (!playing && !_isLooping.value && p >= dur - 80L) {
                        flushActiveHolds()
                        _isRecording.value = false
                        _isPlaying.value = false
                        _positionMs.value = dur
                        glyphController.turnOff(force = false)
                        break
                    }
                    p
                } else {
                    val elapsed = ((SystemClock.elapsedRealtime() - virtualClockStartElapsed) * _playbackSpeed.value).toLong()
                    val raw = virtualBasePositionMs + elapsed
                    if (raw >= dur && !_isLooping.value) {
                        flushActiveHolds()
                        _isRecording.value = false
                        _isPlaying.value = false
                        _positionMs.value = dur
                        glyphController.turnOff(force = false)
                        break
                    }
                    raw % dur
                }

                _positionMs.value = pos
                pushRenderedFrameAt(pos)
                delay(16L) // ~60 Hz timing precision for crisp beat sync
            }
        }
    }

    private fun pushRenderedFrameAt(posMs: Long) {
        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        val hits = _sequence.value.hits
        for (hit in hits) {
            if (posMs in hit.startMs..hit.endMs && hit.channelIndex in 0 until GlyphMapping.CHANNEL_COUNT) {
                frame[hit.channelIndex] = max(frame[hit.channelIndex], hit.brightness)
            }
        }
        // Layer currently held live touches on top so recording lights hardware immediately.
        for ((ch, hold) in activeHolds) {
            if (ch in 0 until GlyphMapping.CHANNEL_COUNT) {
                frame[ch] = max(frame[ch], hold.brightness)
            }
        }
        glyphController.setChannels(frame)
    }

    private fun prepareMediaPlayer(uri: Uri): MediaPlayer? {
        releaseMediaPlayer()
        return try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(appContext, uri)
                isLooping = _isLooping.value
                prepare()
                setOnCompletionListener {
                    if (!_isLooping.value) {
                        flushActiveHolds()
                        _isPlaying.value = false
                        _isRecording.value = false
                        glyphController.turnOff(force = false)
                    }
                }
            }
            mediaPlayer = mp
            mp
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to prepare MediaPlayer for $uri", t)
            null
        }
    }

    private fun applyMediaSpeed(speed: Float) {
        val mp = mediaPlayer ?: return
        runCatching {
            val wasPlaying = mp.isPlaying
            val params = (mp.playbackParams ?: PlaybackParams()).setSpeed(speed)
            mp.playbackParams = params
            if (!wasPlaying) {
                // Setting PlaybackParams can auto-start MediaPlayer on some Android builds.
                mp.pause()
            }
        }.onFailure {
            Log.w(TAG, "PlaybackParams speed adjustment unsupported: ${it.message}")
        }
    }

    private fun releaseMediaPlayer() {
        mediaPlayer?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun extractWaveformAsync(uri: Uri) {
        waveformJob?.cancel()
        waveformJob = scope.launch {
            _isLoadingWaveform.value = true
            val peaks = withContext(Dispatchers.IO) {
                decodeWaveformPeaks(uri, WAVEFORM_BINS)
            }
            _waveform.value = peaks
            _isLoadingWaveform.value = false
        }
    }

    private fun decodeWaveformPeaks(uri: Uri, bins: Int): FloatArray {
        val result = FloatArray(bins)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(appContext, uri, null)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) return fallbackWaveform(bins)
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return fallbackWaveform(bins)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1_000L)
            } else {
                10_000_000L
            }

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxSamplesPerBin = 4000
            var lastSampleTimeUs = 0L

            while (!outputDone && lastSampleTimeUs < durationUs) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            lastSampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(inIdx, 0, sampleSize, lastSampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        val bin = ((info.presentationTimeUs.toDouble() / durationUs.toDouble()) * bins)
                            .toInt()
                            .coerceIn(0, bins - 1)
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.asShortBuffer()
                        val step = max(1, shortBuf.remaining() / maxSamplesPerBin)
                        var localPeak = result[bin]
                        var idx = 0
                        while (idx < shortBuf.remaining()) {
                            val v = abs(shortBuf.get(idx).toInt()) / 32768f
                            if (v > localPeak) localPeak = v
                            idx += step
                        }
                        result[bin] = localPeak
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            val globalMax = result.maxOrNull()?.takeIf { it > 0.01f } ?: return fallbackWaveform(bins)
            for (i in result.indices) {
                result[i] = (result[i] / globalMax).coerceIn(0.08f, 1f)
            }
            return result
        } catch (t: Throwable) {
            Log.w(TAG, "Waveform extraction fallback: ${t.message}")
            return fallbackWaveform(bins)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun fallbackWaveform(bins: Int): FloatArray = FloatArray(bins) { 0.22f }

    private fun formatDuration(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "%d:%02d".format(sec / 60L, sec % 60L)
    }

    companion object {
        private const val TAG = "ComposerEngine"
        private const val WAVEFORM_BINS = 84
        private const val MIN_HIT_DURATION_MS = 65L
    }
}
