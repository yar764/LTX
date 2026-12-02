package com.cutstudio.editor.model

import android.net.Uri
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

/** A video or photo placed on the main track. */
data class Clip(
    val id: String = newId(),
    val uri: Uri,
    val isImage: Boolean,
    val mimeType: String? = null,
    val sourceDurationMs: Long,
    val width: Int,
    val height: Int,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    /** Only for photos: how long the photo stays on screen. */
    val imageDurationMs: Long = 3000,
    val speed: Float = 1f,
    val volume: Float = 1f,
    /** Clockwise degrees: 0, 90, 180, 270. */
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
) {
    /** Length of this clip in the final video. */
    val outDurationMs: Long
        get() = if (isImage) imageDurationMs
        else ((trimEndMs - trimStartMs) / speed).toLong().coerceAtLeast(1)
}

enum class OverlayKind { TEXT, IMAGE }

/** A text, emoji sticker or image sticker floating above the video. */
data class Overlay(
    val id: String = newId(),
    val kind: OverlayKind,
    val text: String = "",
    val imageUri: Uri? = null,
    val color: Int = 0xFFFFFFFF.toInt(),
    val background: Int = 0, // 0 = none
    val bold: Boolean = true,
    /** Height of text/image as a fraction of the canvas height. */
    val size: Float = 0.06f,
    /** Centre position, -1..1 (left..right, top..bottom). */
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val startMs: Long = 0,
    val endMs: Long = 3000,
)

data class AudioTrack(
    val id: String = newId(),
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val volume: Float = 1f,
    val isVoiceover: Boolean = false,
)

enum class Canvas(val label: String, val ratio: Float?) {
    ORIGINAL("اصلی", null),
    R9_16("9:16", 9f / 16f),
    R16_9("16:9", 16f / 9f),
    R1_1("1:1", 1f),
    R4_5("4:5", 4f / 5f),
    R4_3("4:3", 4f / 3f),
    R3_4("3:4", 3f / 4f),
    R21_9("21:9", 21f / 9f),
}

enum class Filter(val label: String) {
    NONE("بدون"),
    BW("سیاه‌وسفید"),
    VINTAGE("قدیمی"),
    VIVID("زنده"),
    WARM("گرم"),
    COOL("سرد"),
    FADE("محو"),
    DRAMA("دراماتیک"),
    INVERT("نگاتیو"),
}

data class Adjust(
    val brightness: Float = 0f, // -1..1
    val contrast: Float = 0f,   // -1..1
    val saturation: Float = 0f, // -100..100
    val warmth: Float = 0f,     // -1..1
    val hue: Float = 0f,        // -180..180
) {
    val isDefault get() = this == Adjust()
}

data class Project(
    val clips: List<Clip> = emptyList(),
    val overlays: List<Overlay> = emptyList(),
    val audios: List<AudioTrack> = emptyList(),
    val canvas: Canvas = Canvas.ORIGINAL,
    val filter: Filter = Filter.NONE,
    val filterStrength: Float = 1f,
    val adjust: Adjust = Adjust(),
    /** Short side of the exported video in pixels. */
    val resolution: Int = 1080,
    val background: Int = 0xFF000000.toInt(),
) {
    val durationMs: Long get() = clips.sumOf { it.outDurationMs }

    fun clipStartMs(index: Int): Long = clips.take(index).sumOf { it.outDurationMs }

    /** Width/height ratio of the output frame. */
    fun aspect(): Float {
        canvas.ratio?.let { return it }
        val first = clips.firstOrNull() ?: return 9f / 16f
        val rotated = first.rotation % 180 != 0
        val w = if (rotated) first.height else first.width
        val h = if (rotated) first.width else first.height
        return if (w > 0 && h > 0) w.toFloat() / h else 9f / 16f
    }

    /** Output size, even numbers, short side = resolution. */
    fun outputSize(): Pair<Int, Int> {
        val a = aspect()
        val (w, h) = if (a < 1f) resolution to (resolution / a) else (resolution * a) to resolution
        fun even(v: Number) = (v.toFloat().toInt() / 2) * 2
        return even(w) to even(h)
    }

    /** Which clip is at a given time, and the time inside that clip. */
    fun locate(timeMs: Long): Pair<Int, Long> {
        var acc = 0L
        clips.forEachIndexed { i, c ->
            if (timeMs < acc + c.outDurationMs) return i to (timeMs - acc)
            acc += c.outDurationMs
        }
        return if (clips.isEmpty()) -1 to 0L else clips.lastIndex to clips.last().outDurationMs
    }
}
