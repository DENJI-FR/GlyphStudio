package com.glyphstudio.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.glyphDataStore: DataStore<Preferences> by preferencesDataStore(name = "glyph_studio_store")

/**
 * Local persistence layer backed by Jetpack DataStore + kotlinx.serialization JSON.
 * Stores user animations (seeded with the 7 starter presets), static editor designs,
 * Composer audio-synced sequences, Reaction Game personal best, Quick Tile mode,
 * master brightness, favorite/last preset IDs, and supports full JSON Export / Import.
 */
class AnimationStore(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val ANIMATIONS_JSON = stringPreferencesKey("animations_json")
        val STATIC_DESIGNS_JSON = stringPreferencesKey("static_designs_json")
        val COMPOSER_SEQUENCES_JSON = stringPreferencesKey("composer_sequences_json")
        val LAST_SEQUENCE_ID = stringPreferencesKey("last_sequence_id")
        val LAST_PRESET_ID = stringPreferencesKey("last_preset_id")
        val FAVORITE_PRESET_ID = stringPreferencesKey("favorite_preset_id")
        val QUICK_TILE_MODE = stringPreferencesKey("quick_tile_mode")
        val ACTIVE_TOY_INDEX = intPreferencesKey("active_toy_index")
        val REACTION_BEST_MS = longPreferencesKey("reaction_best_ms")
        val MASTER_BRIGHTNESS = floatPreferencesKey("master_brightness")
        val LIVE_HARDWARE_SYNC = booleanPreferencesKey("live_hardware_sync")
        val VOLUME_MIRROR_ENABLED = booleanPreferencesKey("volume_mirror_enabled")
        val NOTIF_PROGRESS_ENABLED = booleanPreferencesKey("notif_progress_enabled")
        val VIP_RULES_JSON = stringPreferencesKey("vip_rules_json")
        val JARVIS_BRIDGE_ENABLED = booleanPreferencesKey("jarvis_bridge_enabled")
        val BEDSIDE_MODE_ENABLED = booleanPreferencesKey("bedside_mode_enabled")
        val FLIP_FOCUS_ENABLED = booleanPreferencesKey("flip_focus_enabled")
        val SOFTBOX_BRIGHTNESS = floatPreferencesKey("softbox_brightness")
        val REC_INDICATOR_ENABLED = booleanPreferencesKey("rec_indicator_enabled")
        val REC_INDICATOR_PIXEL = intPreferencesKey("rec_indicator_pixel")
        val REC_INDICATOR_STYLE = stringPreferencesKey("rec_indicator_style")
        val REC_INDICATOR_BRIGHTNESS = floatPreferencesKey("rec_indicator_brightness")
        val REC_INDICATOR_MODE = stringPreferencesKey("rec_indicator_mode")
        val SHAKE_TO_GLYPH_ENABLED = booleanPreferencesKey("shake_to_glyph_enabled")
        val SHAKE_GLYPH_MODE = stringPreferencesKey("shake_glyph_mode")
        val SHAKE_GLYPH_SENSITIVITY = floatPreferencesKey("shake_glyph_sensitivity")
        val SHAKE_GLYPH_BRIGHTNESS = floatPreferencesKey("shake_glyph_brightness")
        val SHAKE_GLYPH_ALLOW_LOCKED = booleanPreferencesKey("shake_glyph_allow_locked")
    }

    val animationsFlow: Flow<List<GlyphAnimation>> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.ANIMATIONS_JSON]
        if (raw.isNullOrBlank()) {
            StarterPresets.all
        } else {
            runCatching { json.decodeFromString<List<GlyphAnimation>>(raw) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.map { it.normalized() }
                ?: StarterPresets.all
        }
    }

    val staticDesignsFlow: Flow<List<GlyphStaticDesign>> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.STATIC_DESIGNS_JSON]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<GlyphStaticDesign>>(raw) }
                .getOrDefault(emptyList())
        }
    }

    val composerSequencesFlow: Flow<List<ComposerSequence>> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.COMPOSER_SEQUENCES_JSON]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<ComposerSequence>>(raw) }
                .getOrDefault(emptyList())
                .map { it.normalized() }
        }
    }

    val lastSequenceIdFlow: Flow<String?> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.LAST_SEQUENCE_ID]
    }

    val quickTileModeFlow: Flow<QuickTileMode> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.QUICK_TILE_MODE]
        QuickTileMode.entries.find { it.name == raw } ?: QuickTileMode.VISUALIZER
    }

    val activeToyIndexFlow: Flow<Int> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.ACTIVE_TOY_INDEX] ?: 0).coerceIn(0, GlyphToyType.entries.lastIndex)
    }

    val reactionBestMsFlow: Flow<Long?> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.REACTION_BEST_MS]?.takeIf { it > 0L }
    }

    val lastPresetIdFlow: Flow<String> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.LAST_PRESET_ID] ?: StarterPresets.all.first().id
    }

    val favoritePresetIdFlow: Flow<String> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.FAVORITE_PRESET_ID] ?: StarterPresets.all.first().id
    }

    val masterBrightnessFlow: Flow<Float> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.MASTER_BRIGHTNESS] ?: 0.85f).coerceIn(0.05f, 1f)
    }

    val liveHardwareSyncFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.LIVE_HARDWARE_SYNC] ?: true
    }

    val volumeMirrorEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.VOLUME_MIRROR_ENABLED] ?: false
    }

    val notifProgressEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.NOTIF_PROGRESS_ENABLED] ?: false
    }

    val vipRulesFlow: Flow<List<VipGlyphRule>> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.VIP_RULES_JSON]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<VipGlyphRule>>(raw) }
                .getOrDefault(emptyList())
        }
    }

    val jarvisBridgeEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.JARVIS_BRIDGE_ENABLED] ?: true
    }

    val bedsideModeEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.BEDSIDE_MODE_ENABLED] ?: false
    }

    val flipFocusEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.FLIP_FOCUS_ENABLED] ?: false
    }

    val softboxBrightnessFlow: Flow<Float> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.SOFTBOX_BRIGHTNESS] ?: 0.70f).coerceIn(0.10f, 1.0f)
    }

    val recIndicatorEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.REC_INDICATOR_ENABLED] ?: false
    }

    val recIndicatorPixelFlow: Flow<Int> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.REC_INDICATOR_PIXEL] ?: RecordingIndicatorDefaults.DEFAULT_PIXEL
        if (raw == RecordingIndicatorDefaults.FULL_B_STRIP || raw in 31..35) raw
        else RecordingIndicatorDefaults.DEFAULT_PIXEL
    }

    val recIndicatorStyleFlow: Flow<RecordingBlinkStyle> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.REC_INDICATOR_STYLE]
        RecordingBlinkStyle.entries.find { it.name == raw } ?: RecordingBlinkStyle.SMOOTH_PULSE
    }

    val recIndicatorBrightnessFlow: Flow<Float> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.REC_INDICATOR_BRIGHTNESS] ?: RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS).coerceIn(0.10f, 1.0f)
    }

    val recIndicatorModeFlow: Flow<RecordingDetectionMode> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.REC_INDICATOR_MODE]
        RecordingDetectionMode.entries.find { it.name == raw } ?: RecordingDetectionMode.CAMERA_ACTIVE
    }

    val shakeToGlyphEnabledFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.SHAKE_TO_GLYPH_ENABLED] ?: ShakeGlyphDefaults.DEFAULT_ENABLED
    }

    val shakeGlyphModeFlow: Flow<ShakeGlyphMode> = context.glyphDataStore.data.map { prefs ->
        val raw = prefs[Keys.SHAKE_GLYPH_MODE]
        ShakeGlyphMode.entries.find { it.name == raw } ?: ShakeGlyphMode.TORCH_TOGGLE
    }

    val shakeGlyphSensitivityFlow: Flow<Float> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.SHAKE_GLYPH_SENSITIVITY] ?: ShakeGlyphDefaults.DEFAULT_SENSITIVITY).coerceIn(0f, 1f)
    }

    val shakeGlyphBrightnessFlow: Flow<Float> = context.glyphDataStore.data.map { prefs ->
        (prefs[Keys.SHAKE_GLYPH_BRIGHTNESS] ?: ShakeGlyphDefaults.DEFAULT_BRIGHTNESS).coerceIn(0.15f, 1.0f)
    }

    val shakeGlyphAllowLockedFlow: Flow<Boolean> = context.glyphDataStore.data.map { prefs ->
        prefs[Keys.SHAKE_GLYPH_ALLOW_LOCKED] ?: ShakeGlyphDefaults.DEFAULT_ALLOW_LOCKED
    }

    suspend fun saveAnimations(list: List<GlyphAnimation>) {
        val sanitized = if (list.isEmpty()) StarterPresets.all else list.map { it.normalized() }
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.ANIMATIONS_JSON] = json.encodeToString(sanitized)
        }
    }

    suspend fun upsertAnimation(animation: GlyphAnimation) {
        val current = animationsFlow.first().toMutableList()
        val idx = current.indexOfFirst { it.id == animation.id }
        val normalized = animation.normalized()
        if (idx >= 0) current[idx] = normalized else current.add(0, normalized)
        saveAnimations(current)
    }

    suspend fun deleteAnimation(id: String) {
        val current = animationsFlow.first().filterNot { it.id == id }
        saveAnimations(current)
    }

    suspend fun saveStaticDesign(name: String, frame: FloatArray) {
        val current = staticDesignsFlow.first().toMutableList()
        current.add(
            0,
            GlyphStaticDesign(
                id = UUID.randomUUID().toString(),
                name = name.ifBlank { "Untitled Design" },
                frame = GlyphFrameData.fromFloatArray(frame)
            )
        )
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.STATIC_DESIGNS_JSON] = json.encodeToString(current)
        }
    }

    suspend fun deleteStaticDesign(id: String) {
        val current = staticDesignsFlow.first().filterNot { it.id == id }
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.STATIC_DESIGNS_JSON] = json.encodeToString(current)
        }
    }

    suspend fun setLastPresetId(id: String) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.LAST_PRESET_ID] = id
        }
    }

    suspend fun setFavoritePresetId(id: String) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.FAVORITE_PRESET_ID] = id
        }
    }

    suspend fun setMasterBrightness(value: Float) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.MASTER_BRIGHTNESS] = value.coerceIn(0.05f, 1f)
        }
    }

    suspend fun setLiveHardwareSync(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.LIVE_HARDWARE_SYNC] = enabled
        }
    }

    suspend fun resetStarterPresets() {
        val customOnly = animationsFlow.first().filterNot { it.isBuiltIn }
        saveAnimations(StarterPresets.all + customOnly)
    }

    /**
     * Exports a single animation or the full library as a shareable JSON string.
     */
    suspend fun exportAllAsJson(): String {
        val bundle = GlyphExportBundle(
            schemaVersion = 1,
            device = "24111",
            animations = animationsFlow.first(),
            staticDesigns = staticDesignsFlow.first()
        )
        return json.encodeToString(bundle)
    }

    fun exportAnimationAsJson(animation: GlyphAnimation): String {
        val bundle = GlyphExportBundle(
            schemaVersion = 1,
            device = "24111",
            animations = listOf(animation.normalized())
        )
        return json.encodeToString(bundle)
    }

    /**
     * Imports a JSON bundle (or single [GlyphAnimation]) and merges it cleanly with fresh IDs.
     * Returns the count of imported items, or a failure if invalid JSON.
     */
    suspend fun importFromJson(rawJson: String): Result<Int> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "JSON payload is empty." }

        val importedBundle: GlyphExportBundle = runCatching {
            json.decodeFromString<GlyphExportBundle>(trimmed)
        }.recoverCatching {
            val single = json.decodeFromString<GlyphAnimation>(trimmed)
            GlyphExportBundle(animations = listOf(single))
        }.getOrThrow()

        var importedCount = 0
        if (importedBundle.animations.isNotEmpty()) {
            val current = animationsFlow.first().toMutableList()
            importedBundle.animations.forEach { anim ->
                current.add(
                    0,
                    anim.copy(
                        id = "imp_${UUID.randomUUID()}",
                        isBuiltIn = false,
                        frames = anim.frames.map { it.copy(id = UUID.randomUUID().toString()) }
                    ).normalized()
                )
                importedCount++
            }
            saveAnimations(current)
        }
        if (importedBundle.staticDesigns.isNotEmpty()) {
            val current = staticDesignsFlow.first().toMutableList()
            importedBundle.staticDesigns.forEach { design ->
                current.add(
                    0,
                    design.copy(
                        id = "imp_${UUID.randomUUID()}",
                        frame = design.frame.copy(id = UUID.randomUUID().toString())
                    )
                )
                importedCount++
            }
            context.glyphDataStore.edit { prefs ->
                prefs[Keys.STATIC_DESIGNS_JSON] = json.encodeToString(current)
            }
        }
        require(importedCount > 0) { "No animations or static designs found in JSON." }
        importedCount
    }

    suspend fun upsertComposerSequence(sequence: ComposerSequence) {
        val normalized = sequence.normalized()
        val current = composerSequencesFlow.first().toMutableList()
        val idx = current.indexOfFirst { it.id == normalized.id }
        if (idx >= 0) current[idx] = normalized else current.add(0, normalized)
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.COMPOSER_SEQUENCES_JSON] = json.encodeToString(current)
            prefs[Keys.LAST_SEQUENCE_ID] = normalized.id
        }
    }

    suspend fun deleteComposerSequence(id: String) {
        val current = composerSequencesFlow.first().filterNot { it.id == id }
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.COMPOSER_SEQUENCES_JSON] = json.encodeToString(current)
            if (prefs[Keys.LAST_SEQUENCE_ID] == id) {
                if (current.isNotEmpty()) {
                    prefs[Keys.LAST_SEQUENCE_ID] = current.first().id
                } else {
                    prefs.remove(Keys.LAST_SEQUENCE_ID)
                }
            }
        }
    }

    suspend fun setLastSequenceId(id: String) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.LAST_SEQUENCE_ID] = id
        }
    }

    suspend fun setQuickTileMode(mode: QuickTileMode) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.QUICK_TILE_MODE] = mode.name
        }
    }

    suspend fun updateReactionBestMs(timeMs: Long): Boolean {
        if (timeMs <= 0L) return false
        var isNewBest = false
        context.glyphDataStore.edit { prefs ->
            val current = prefs[Keys.REACTION_BEST_MS]
            if (current == null || current <= 0L || timeMs < current) {
                prefs[Keys.REACTION_BEST_MS] = timeMs
                isNewBest = true
            }
        }
        return isNewBest
    }

    fun exportSequenceAsJson(sequence: ComposerSequence): String {
        val bundle = ComposerExportBundle(
            schemaVersion = 1,
            device = "24111",
            sequences = listOf(sequence.normalized())
        )
        return json.encodeToString(bundle)
    }

    suspend fun importSequenceFromJson(rawJson: String): Result<ComposerSequence> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "JSON payload is empty." }

        val sequences: List<ComposerSequence> = runCatching {
            json.decodeFromString<ComposerExportBundle>(trimmed).sequences
        }.recoverCatching {
            listOf(json.decodeFromString<ComposerSequence>(trimmed))
        }.getOrThrow()

        require(sequences.isNotEmpty()) { "No Composer sequences found in JSON." }
        var firstImported: ComposerSequence? = null
        sequences.forEach { seq ->
            val withFreshId = seq.copy(
                id = "seq_${UUID.randomUUID()}",
                hits = seq.hits.map { it.copy(id = UUID.randomUUID().toString()) }
            ).normalized()
            upsertComposerSequence(withFreshId)
            if (firstImported == null) firstImported = withFreshId
        }
        firstImported!!
    }

    suspend fun clearReactionBestMs() {
        context.glyphDataStore.edit { prefs ->
            prefs.remove(Keys.REACTION_BEST_MS)
        }
    }

    suspend fun setActiveToyIndex(index: Int) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_TOY_INDEX] = index.coerceIn(0, GlyphToyType.entries.lastIndex)
        }
    }

    suspend fun setVolumeMirrorEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.VOLUME_MIRROR_ENABLED] = enabled
        }
    }

    suspend fun setNotifProgressEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.NOTIF_PROGRESS_ENABLED] = enabled
        }
    }

    suspend fun upsertVipRule(rule: VipGlyphRule) {
        val current = vipRulesFlow.first().toMutableList()
        val idx = current.indexOfFirst { it.id == rule.id }
        if (idx >= 0) current[idx] = rule else current.add(0, rule)
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.VIP_RULES_JSON] = json.encodeToString(current)
        }
    }

    suspend fun deleteVipRule(id: String) {
        val current = vipRulesFlow.first().filterNot { it.id == id }
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.VIP_RULES_JSON] = json.encodeToString(current)
        }
    }

    suspend fun setJarvisBridgeEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.JARVIS_BRIDGE_ENABLED] = enabled
        }
    }

    suspend fun setBedsideModeEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.BEDSIDE_MODE_ENABLED] = enabled
        }
    }

    suspend fun setFlipFocusEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.FLIP_FOCUS_ENABLED] = enabled
        }
    }

    suspend fun setSoftboxBrightness(value: Float) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SOFTBOX_BRIGHTNESS] = value.coerceIn(0.10f, 1.0f)
        }
    }

    suspend fun setRecIndicatorEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.REC_INDICATOR_ENABLED] = enabled
        }
    }

    suspend fun setRecIndicatorPixel(pixel: Int) {
        val valid = if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP || pixel in 31..35) {
            pixel
        } else {
            RecordingIndicatorDefaults.DEFAULT_PIXEL
        }
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.REC_INDICATOR_PIXEL] = valid
        }
    }

    suspend fun setRecIndicatorStyle(style: RecordingBlinkStyle) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.REC_INDICATOR_STYLE] = style.name
        }
    }

    suspend fun setRecIndicatorBrightness(value: Float) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.REC_INDICATOR_BRIGHTNESS] = value.coerceIn(0.10f, 1.0f)
        }
    }

    suspend fun setRecIndicatorMode(mode: RecordingDetectionMode) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.REC_INDICATOR_MODE] = mode.name
        }
    }

    suspend fun setShakeToGlyphEnabled(enabled: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SHAKE_TO_GLYPH_ENABLED] = enabled
        }
    }

    suspend fun setShakeGlyphMode(mode: ShakeGlyphMode) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SHAKE_GLYPH_MODE] = mode.name
        }
    }

    suspend fun setShakeGlyphSensitivity(value: Float) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SHAKE_GLYPH_SENSITIVITY] = value.coerceIn(0f, 1f)
        }
    }

    suspend fun setShakeGlyphBrightness(value: Float) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SHAKE_GLYPH_BRIGHTNESS] = value.coerceIn(0.15f, 1.0f)
        }
    }

    suspend fun setShakeGlyphAllowLocked(allowed: Boolean) {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.SHAKE_GLYPH_ALLOW_LOCKED] = allowed
        }
    }

    suspend fun resetSystemFeedbackSettings() {
        context.glyphDataStore.edit { prefs ->
            prefs[Keys.VOLUME_MIRROR_ENABLED] = false
            prefs[Keys.NOTIF_PROGRESS_ENABLED] = false
            prefs[Keys.JARVIS_BRIDGE_ENABLED] = true
            prefs[Keys.BEDSIDE_MODE_ENABLED] = false
            prefs[Keys.FLIP_FOCUS_ENABLED] = false
            prefs[Keys.SOFTBOX_BRIGHTNESS] = 0.70f
            prefs[Keys.REC_INDICATOR_ENABLED] = false
            prefs[Keys.REC_INDICATOR_PIXEL] = RecordingIndicatorDefaults.DEFAULT_PIXEL
            prefs[Keys.REC_INDICATOR_STYLE] = RecordingBlinkStyle.SMOOTH_PULSE.name
            prefs[Keys.REC_INDICATOR_BRIGHTNESS] = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS
            prefs[Keys.REC_INDICATOR_MODE] = RecordingDetectionMode.CAMERA_ACTIVE.name
            prefs[Keys.SHAKE_TO_GLYPH_ENABLED] = ShakeGlyphDefaults.DEFAULT_ENABLED
            prefs[Keys.SHAKE_GLYPH_MODE] = ShakeGlyphMode.TORCH_TOGGLE.name
            prefs[Keys.SHAKE_GLYPH_SENSITIVITY] = ShakeGlyphDefaults.DEFAULT_SENSITIVITY
            prefs[Keys.SHAKE_GLYPH_BRIGHTNESS] = ShakeGlyphDefaults.DEFAULT_BRIGHTNESS
            prefs[Keys.SHAKE_GLYPH_ALLOW_LOCKED] = ShakeGlyphDefaults.DEFAULT_ALLOW_LOCKED
            prefs.remove(Keys.VIP_RULES_JSON)
        }
    }

    companion object {
        const val DEFAULT_MASTER_BRIGHTNESS = 0.85f
        const val DEFAULT_LIVE_HARDWARE_SYNC = true
    }
}
