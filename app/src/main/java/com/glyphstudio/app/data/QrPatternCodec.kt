package com.glyphstudio.app.data

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import com.glyphstudio.app.glyph.GlyphMapping
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt

/**
 * Compact payload decoded from a GlyphStudio QR Code Pattern Drop.
 */
sealed interface QrDropPayload {
    data class StaticFrame(val channels: FloatArray) : QrDropPayload
    data class Sequence(val sequence: ComposerSequence) : QrDropPayload
    data class Animation(val animation: GlyphAnimation) : QrDropPayload
}

/**
 * Encodes and decodes compact 36-channel Glyph art, short Composer sequences, and short
 * frame-by-frame animations into monochrome QR bitmaps using ZXing Core.
 *
 * Wire format:
 * - `GPF1:<base64url>` — 36 quantized bytes (`0..100`) for a static frame
 * - `GPS1:<base64url>` — gzip-compressed compact JSON [CompactSequence]
 * - `GPA1:<base64url>` — gzip-compressed compact JSON [CompactAnimation]
 */
object QrPatternCodec {

    private const val PREFIX_FRAME = "GPF1:"
    private const val PREFIX_SEQUENCE = "GPS1:"
    private const val PREFIX_ANIMATION = "GPA1:"
    private const val MAX_QR_PAYLOAD_BYTES = 2_200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    @Serializable
    private data class CompactSequence(
        val n: String,
        val d: Long,
        val h: List<List<Int>> // [channel, startMs, durationMs, brightnessPct]
    )

    @Serializable
    private data class CompactAnimation(
        val n: String,
        val d: Int,
        val l: Boolean = true,
        val p: Boolean = false,
        val f: List<List<Int>> // each frame: 36 quantized values 0..100
    )

    fun encodeFrame(channels: FloatArray): String {
        val bytes = ByteArray(GlyphMapping.CHANNEL_COUNT) { i ->
            val v = if (i < channels.size) channels[i] else 0f
            (v.coerceIn(0f, 1f) * 100f).roundToInt().toByte()
        }
        return PREFIX_FRAME + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun encodeSequence(sequence: ComposerSequence): Result<String> = runCatching {
        val normalized = sequence.normalized()
        val cappedHits = normalized.hits.take(120)
        val compact = CompactSequence(
            n = normalized.name.take(32),
            d = normalized.durationMs,
            h = cappedHits.map {
                listOf(
                    it.channelIndex,
                    it.startMs.toInt(),
                    it.durationMs.toInt(),
                    (it.brightness * 100f).roundToInt().coerceIn(5, 100)
                )
            }
        )
        val payload = PREFIX_SEQUENCE + gzipBase64(json.encodeToString(compact))
        require(payload.length <= MAX_QR_PAYLOAD_BYTES) {
            "Sequence is too large for a single QR code (${payload.length} chars). Try fewer hits or JSON export."
        }
        payload
    }

    fun encodeAnimation(animation: GlyphAnimation): Result<String> = runCatching {
        val normalized = animation.normalized()
        val cappedFrames = normalized.frames.take(24)
        val compact = CompactAnimation(
            n = normalized.name.take(32),
            d = normalized.frameDurationMs,
            l = normalized.loop,
            p = normalized.pingPong,
            f = cappedFrames.map { frame ->
                val arr = frame.toFloatArray()
                List(GlyphMapping.CHANNEL_COUNT) { i ->
                    (arr[i].coerceIn(0f, 1f) * 100f).roundToInt()
                }
            }
        )
        val payload = PREFIX_ANIMATION + gzipBase64(json.encodeToString(compact))
        require(payload.length <= MAX_QR_PAYLOAD_BYTES) {
            "Animation is too large for a single QR code (${payload.length} chars). Try shorter clips or JSON export."
        }
        payload
    }

    fun decodePayload(raw: String): Result<QrDropPayload> = runCatching {
        val trimmed = raw.trim()
        when {
            trimmed.startsWith(PREFIX_FRAME) -> {
                val bytes = Base64.decode(trimmed.removePrefix(PREFIX_FRAME), Base64.URL_SAFE or Base64.NO_WRAP)
                require(bytes.size == GlyphMapping.CHANNEL_COUNT) { "Expected 36 Glyph channels." }
                QrDropPayload.StaticFrame(
                    FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
                        (bytes[i].toInt() and 0xFF).coerceIn(0, 100) / 100f
                    }
                )
            }

            trimmed.startsWith(PREFIX_SEQUENCE) -> {
                val inflated = gunzipBase64(trimmed.removePrefix(PREFIX_SEQUENCE))
                val compact = json.decodeFromString<CompactSequence>(inflated)
                val hits = compact.h.mapNotNull { row ->
                    if (row.size < 4) return@mapNotNull null
                    ComposerHit(
                        id = UUID.randomUUID().toString(),
                        channelIndex = row[0].coerceIn(0, GlyphMapping.CHANNEL_COUNT - 1),
                        startMs = row[1].toLong().coerceAtLeast(0L),
                        durationMs = row[2].toLong().coerceAtLeast(30L),
                        brightness = row[3].coerceIn(5, 100) / 100f
                    )
                }
                QrDropPayload.Sequence(
                    ComposerSequence(
                        id = "qr_${UUID.randomUUID()}",
                        name = compact.n.ifBlank { "QR Sequence" },
                        audioUri = null,
                        audioName = "QR Drop",
                        durationMs = compact.d.coerceAtLeast(1_000L),
                        hits = hits
                    ).normalized()
                )
            }

            trimmed.startsWith(PREFIX_ANIMATION) -> {
                val inflated = gunzipBase64(trimmed.removePrefix(PREFIX_ANIMATION))
                val compact = json.decodeFromString<CompactAnimation>(inflated)
                val frames = compact.f.map { values ->
                    GlyphFrameData(
                        id = UUID.randomUUID().toString(),
                        channels = List(GlyphMapping.CHANNEL_COUNT) { i ->
                            val rawByte = if (i < values.size) values[i] else 0
                            rawByte.coerceIn(0, 100) / 100f
                        }
                    )
                }
                QrDropPayload.Animation(
                    GlyphAnimation(
                        id = "qr_${UUID.randomUUID()}",
                        name = compact.n.ifBlank { "QR Animation" },
                        frames = frames,
                        frameDurationMs = compact.d,
                        loop = compact.l,
                        pingPong = compact.p,
                        isBuiltIn = false
                    ).normalized()
                )
            }

            else -> error("Not a GlyphStudio QR payload (expected GPF1:, GPS1:, or GPA1:).")
        }
    }

    /**
     * Renders a crisp monochrome QR Bitmap with generous quiet-zone margin for reliable scanning.
     */
    fun renderQrBitmap(payload: String, sizePx: Int = 640): Result<Bitmap> = runCatching {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val offset = y * w
            for (x in 0 until w) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Decodes a QR code string from a camera snapshot or gallery image, with fallback binarizers.
     */
    fun scanBitmap(bitmap: Bitmap): Result<String> = runCatching {
        val maxDim = 1024
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val ratio = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
                (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }

        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
        )
        val reader = QRCodeReader()

        val text = runCatching {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        }.recoverCatching {
            reader.reset()
            reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text
        }.recoverCatching {
            reader.reset()
            reader.decode(BinaryBitmap(HybridBinarizer(source.invert())), hints).text
        }.getOrThrow()

        if (scaled !== bitmap) scaled.recycle()
        text
    }

    private fun gzipBase64(text: String): String {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun gunzipBase64(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
