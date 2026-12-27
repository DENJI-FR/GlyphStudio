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

    companion object {
        const val DEFAULT_MASTER_BRIGHTNESS = 0.85f
        const val DEFAULT_LIVE_HARDWARE_SYNC = true
    }
}
