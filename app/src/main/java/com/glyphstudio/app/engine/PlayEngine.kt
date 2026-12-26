package com.glyphstudio.app.engine

import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Phases of the Reaction Speed Game on the 36-segment Phone (3a) ring.
 */
enum class ReactionPhase {
    IDLE,
    COUNTDOWN,
    WAITING,
    FLASH,
    TOO_EARLY,
    RESULT
}

/**
 * Engine backing the Fun Extras (`Play` tab):
 * - Reaction Speed Game (Arc C countdown → random delay → 36-LED white flash → ms timing)
 * - Morse Code Beacon (text → ITU Morse transmitted across all 36 LEDs with adjustable WPM)
 * - Visual BPM Metronome (40–220 BPM, tap tempo, downbeat on Strip B, sub-beats on Arcs C & A)
 */
class PlayEngine(
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) {
    // --- Reaction Speed Game ---
    private var reactionJob: Job? = null
    private var flashTimestampNs = 0L

    private val _reactionPhase = MutableStateFlow(ReactionPhase.IDLE)
    val reactionPhase: StateFlow<ReactionPhase> = _reactionPhase.asStateFlow()

    private val _lastReactionMs = MutableStateFlow<Long?>(null)
    val lastReactionMs: StateFlow<Long?> = _lastReactionMs.asStateFlow()

    // --- Morse Code Beacon ---
    private var morseJob: Job? = null

    private val _morseRunning = MutableStateFlow(false)
    val morseRunning: StateFlow<Boolean> = _morseRunning.asStateFlow()

    private val _morseWpm = MutableStateFlow(14)
    val morseWpm: StateFlow<Int> = _morseWpm.asStateFlow()

    private val _morseLoop = MutableStateFlow(false)
    val morseLoop: StateFlow<Boolean> = _morseLoop.asStateFlow()

    private val _morseActiveChar = MutableStateFlow("")
    val morseActiveChar: StateFlow<String> = _morseActiveChar.asStateFlow()

    private val _morseActivePattern = MutableStateFlow("")
    val morseActivePattern: StateFlow<String> = _morseActivePattern.asStateFlow()

    // --- Visual BPM Metronome ---
    private var metronomeJob: Job? = null
    private val tapTimestamps = ArrayDeque<Long>()

    private val _metronomeRunning = MutableStateFlow(false)
    val metronomeRunning: StateFlow<Boolean> = _metronomeRunning.asStateFlow()

    private val _bpm = MutableStateFlow(120)
    val bpm: StateFlow<Int> = _bpm.asStateFlow()

    private val _beatsPerBar = MutableStateFlow(4)
    val beatsPerBar: StateFlow<Int> = _beatsPerBar.asStateFlow()

    private val _currentBeat = MutableStateFlow(0)
    val currentBeat: StateFlow<Int> = _currentBeat.asStateFlow()

    // ==================== REACTION SPEED GAME ====================

    fun startReactionGame() {
        stopMorse(clearHardware = false)
        stopMetronome(clearHardware = false)
        reactionJob?.cancel()
        _lastReactionMs.value = null
        _reactionPhase.value = ReactionPhase.COUNTDOWN

        reactionJob = scope.launch {
            // Smooth countdown sweep draining Arc C (C1..C20 -> 0..19)
            val totalC = GlyphMapping.C_RANGE.count()
            for (remaining in totalC downTo 1) {
                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                for (k in 0 until remaining) {
                    frame[GlyphMapping.C_RANGE.first + k] = 0.72f
                }
                glyphController.setChannels(frame)
                delay(75L)
            }

            // Brief dark suspense delay before the 36-LED white flash
            glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
            _reactionPhase.value = ReactionPhase.WAITING
            val waitMs = Random.nextLong(900L, 3200L)
            delay(waitMs)

            // GO! Full 36-pixel white flash
            flashTimestampNs = System.nanoTime()
            _reactionPhase.value = ReactionPhase.FLASH
            glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
        }
    }

    /**
     * Handles a screen tap during the Reaction Speed Game.
     * Returns the measured reaction time in milliseconds if valid, or `null` otherwise.
     */
    fun onReactionTap(): Long? {
        return when (_reactionPhase.value) {
            ReactionPhase.COUNTDOWN, ReactionPhase.WAITING -> {
                reactionJob?.cancel()
                reactionJob = null
                _reactionPhase.value = ReactionPhase.TOO_EARLY
                scope.launch {
                    // Quick double warning blink on Strip B
                    repeat(2) {
                        val warn = FloatArray(GlyphMapping.CHANNEL_COUNT)
                        for (i in GlyphMapping.B_RANGE) warn[i] = 1f
                        glyphController.setChannels(warn)
                        delay(110L)
                        glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                        delay(90L)
                    }
                }
                null
            }

            ReactionPhase.FLASH -> {
                val elapsedMs = ((System.nanoTime() - flashTimestampNs) / 1_000_000L).coerceAtLeast(1L)
                _lastReactionMs.value = elapsedMs
                _reactionPhase.value = ReactionPhase.RESULT
                glyphController.turnOff(force = false)
                elapsedMs
            }

            ReactionPhase.IDLE, ReactionPhase.TOO_EARLY, ReactionPhase.RESULT -> null
        }
    }

    fun stopReactionGame(clearHardware: Boolean = false) {
        reactionJob?.cancel()
        reactionJob = null
        _reactionPhase.value = ReactionPhase.IDLE
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    // ==================== MORSE CODE BEACON ====================

    fun setMorseWpm(wpm: Int) {
        _morseWpm.value = wpm.coerceIn(5, 35)
    }

    fun setMorseLoop(loop: Boolean) {
        _morseLoop.value = loop
    }

    fun encodeMorsePreview(text: String): String {
        return text.uppercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" / ") { word ->
            word.mapNotNull { MORSE_TABLE[it] }.joinToString(" ")
        }
    }

    fun startMorse(text: String) {
        val cleaned = text.uppercase().trim()
        if (cleaned.isEmpty()) return

        stopReactionGame(clearHardware = false)
        stopMetronome(clearHardware = false)
        morseJob?.cancel()
        _morseRunning.value = true

        morseJob = scope.launch {
            val fullOn = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
            val fullOff = FloatArray(GlyphMapping.CHANNEL_COUNT)

            do {
                val chars = cleaned.toCharArray()
                for ((idx, ch) in chars.withIndex()) {
                    if (!isActive) break
                    val unitMs = (1200L / _morseWpm.value.coerceIn(5, 35)).coerceAtLeast(30L)
                    if (ch == ' ') {
                        _morseActiveChar.value = "SPACE"
                        _morseActivePattern.value = "/"
                        glyphController.setChannels(fullOff)
                        delay(unitMs * 4L) // 3 already waited after previous char => 7 units total
                        continue
                    }
                    val code = MORSE_TABLE[ch] ?: continue
                    _morseActiveChar.value = ch.toString()
                    _morseActivePattern.value = code

                    for ((symIdx, sym) in code.withIndex()) {
                        if (!isActive) break
                        glyphController.setChannels(fullOn)
                        delay(if (sym == '.') unitMs else unitMs * 3L)
                        glyphController.setChannels(fullOff)
                        if (symIdx < code.lastIndex) {
                            delay(unitMs) // inter-element gap
                        }
                    }
                    if (idx < chars.lastIndex && chars[idx + 1] != ' ') {
                        delay(unitMs * 3L) // inter-letter gap
                    }
                }
                if (_morseLoop.value && isActive) {
                    delay(900L)
                }
            } while (_morseLoop.value && isActive)

            _morseRunning.value = false
            _morseActiveChar.value = ""
            _morseActivePattern.value = ""
            glyphController.setChannels(fullOff)
        }
    }

    fun stopMorse(clearHardware: Boolean = false) {
        morseJob?.cancel()
        morseJob = null
        _morseRunning.value = false
        _morseActiveChar.value = ""
        _morseActivePattern.value = ""
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    // ==================== VISUAL BPM METRONOME ====================

    fun setBpm(value: Int) {
        _bpm.value = value.coerceIn(40, 220)
    }

    fun setBeatsPerBar(beats: Int) {
        _beatsPerBar.value = beats.coerceIn(2, 8)
    }

    fun tapTempo() {
        val now = System.currentTimeMillis()
        val last = tapTimestamps.lastOrNull()
        if (last != null && now - last > 2200L) {
            tapTimestamps.clear()
        }
        tapTimestamps.addLast(now)
        while (tapTimestamps.size > 5) tapTimestamps.removeFirst()
        if (tapTimestamps.size >= 2) {
            var totalInterval = 0L
            val list = tapTimestamps.toList()
            for (i in 1 until list.size) {
                totalInterval += (list[i] - list[i - 1])
            }
            val avgMs = totalInterval.toFloat() / (list.size - 1)
            if (avgMs > 0f) {
                _bpm.value = (60_000f / avgMs).roundToInt().coerceIn(40, 220)
            }
        }
    }

    fun startMetronome() {
        stopReactionGame(clearHardware = false)
        stopMorse(clearHardware = false)
        metronomeJob?.cancel()
        _metronomeRunning.value = true

        metronomeJob = scope.launch {
            var beatIndex = 0
            while (isActive) {
                val totalBeats = _beatsPerBar.value.coerceIn(2, 8)
                val beatInBar = beatIndex % totalBeats
                _currentBeat.value = beatInBar + 1

                val periodMs = (60_000L / _bpm.value.coerceIn(40, 220)).coerceAtLeast(250L)
                val flashMs = (periodMs * 0.28f).toLong().coerceIn(45L, 120L)

                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                if (beatInBar == 0) {
                    // Crisp downbeat on Strip B + subtle rim on Arcs C & A
                    for (i in GlyphMapping.B_RANGE) frame[i] = 1.0f
                    frame[GlyphMapping.C_RANGE.first] = 0.45f
                    frame[GlyphMapping.A_RANGE.last] = 0.45f
                } else {
                    // Sub-beats alternate smoothly across Arcs C and A
                    if (beatInBar % 2 == 1) {
                        for (i in GlyphMapping.C_RANGE) frame[i] = 0.85f
                    } else {
                        for (i in GlyphMapping.A_RANGE) frame[i] = 0.85f
                    }
                }
                glyphController.setChannels(frame)
                delay(flashMs)
                glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                delay((periodMs - flashMs).coerceAtLeast(40L))
                beatIndex++
            }
        }
    }

    fun stopMetronome(clearHardware: Boolean = false) {
        metronomeJob?.cancel()
        metronomeJob = null
        _metronomeRunning.value = false
        _currentBeat.value = 0
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun stopAll(clearHardware: Boolean = false) {
        stopReactionGame(clearHardware = false)
        stopMorse(clearHardware = false)
        stopMetronome(clearHardware = false)
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun resetToDefaults() {
        stopAll(clearHardware = true)
        _lastReactionMs.value = null
        _morseWpm.value = 14
        _morseLoop.value = false
        _bpm.value = 120
        _beatsPerBar.value = 4
        tapTimestamps.clear()
    }

    companion object {
        private val MORSE_TABLE: Map<Char, String> = mapOf(
            'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
            'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
            'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
            'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
            'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
            'Z' to "--..",
            '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
            '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
            '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '!' to "-.-.--",
            '-' to "-....-", '/' to "-..-."
        )
    }
}
