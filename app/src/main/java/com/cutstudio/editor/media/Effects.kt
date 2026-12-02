@file:Suppress("UnsafeOptInUsageError")

package com.cutstudio.editor.media

import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import com.cutstudio.editor.model.Adjust
import com.cutstudio.editor.model.Filter
import kotlin.math.max
import kotlin.math.min

/** Fixed 4x4 colour matrix (column-major, RGBA). */
class ColorMatrixEffect(private val m: FloatArray) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
}

/** Row-major 3x3 colour mix -> column-major 4x4 matrix. */
private fun mix3(
    rr: Float, rg: Float, rb: Float,
    gr: Float, gg: Float, gb: Float,
    br: Float, bg: Float, bb: Float,
) = floatArrayOf(
    rr, gr, br, 0f,
    rg, gg, bg, 0f,
    rb, gb, bb, 0f,
    0f, 0f, 0f, 1f,
)

private fun lerpMatrix(m: FloatArray, t: Float): FloatArray {
    val id = mix3(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    return FloatArray(16) { id[it] + (m[it] - id[it]) * t }
}

/**
 * Fade from/to black at the start/end of a clip. Timestamps are taken relative to the
 * first frame this effect sees, so it works no matter how the pipeline offsets them.
 */
class FadeEffect(
    private val clipDurationUs: Long,
    private val fadeIn: Boolean,
    private val fadeOut: Boolean,
    private val fadeUs: Long = 600_000,
) : RgbMatrix {
    private var firstUs = C.TIME_UNSET
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
        val t = presentationTimeUs - firstUs
        var f = 1f
        if (fadeIn) f = min(f, t.toFloat() / fadeUs)
        if (fadeOut) f = min(f, (clipDurationUs - t).toFloat() / fadeUs)
        f = f.coerceIn(0f, 1f)
        return floatArrayOf(f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, 1f)
    }
}

/** Tracks time within a clip, mapped onto the whole project timeline. */
class ClipClock(private val clipStartUs: Long) {
    private var firstUs = C.TIME_UNSET
    fun globalUs(presentationTimeUs: Long): Long {
        if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
        return clipStartUs + (presentationTimeUs - firstUs)
    }
}

/** Text overlay that is only visible between [startUs] and [endUs] on the project timeline. */
class TimedTextOverlay(
    private val text: SpannableString,
    private val clock: ClipClock,
    private val startUs: Long,
    private val endUs: Long,
    private val visible: StaticOverlaySettings,
    private val hidden: StaticOverlaySettings,
) : TextOverlay() {
    override fun getText(presentationTimeUs: Long): SpannableString = text
    override fun getOverlaySettings(presentationTimeUs: Long) =
        if (clock.globalUs(presentationTimeUs) in startUs until endUs) visible else hidden
}

/** Image sticker that is only visible between [startUs] and [endUs]. */
class TimedBitmapOverlay(
    private val bitmap: Bitmap,
    private val clock: ClipClock,
    private val startUs: Long,
    private val endUs: Long,
    private val visible: StaticOverlaySettings,
    private val hidden: StaticOverlaySettings,
) : BitmapOverlay() {
    override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap
    override fun getOverlaySettings(presentationTimeUs: Long) =
        if (clock.globalUs(presentationTimeUs) in startUs until endUs) visible else hidden
}

object EffectFactory {

    fun styledText(
        text: String, color: Int, background: Int, bold: Boolean, sizePx: Int,
    ): SpannableString {
        val s = SpannableString(text.ifEmpty { " " })
        val flags = Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        s.setSpan(ForegroundColorSpan(color), 0, s.length, flags)
        s.setSpan(AbsoluteSizeSpan(max(8, sizePx)), 0, s.length, flags)
        if (bold) s.setSpan(StyleSpan(Typeface.BOLD), 0, s.length, flags)
        if (background != 0) s.setSpan(BackgroundColorSpan(background), 0, s.length, flags)
        return s
    }

    fun transform(rotation: Int, flipH: Boolean, flipV: Boolean): Effect? {
        if (rotation % 360 == 0 && !flipH && !flipV) return null
        return ScaleAndRotateTransformation.Builder()
            // Media3 rotates counter-clockwise; our model stores clockwise degrees.
            .setRotationDegrees(((360 - rotation) % 360).toFloat())
            .setScale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
            .build()
    }

    /** Colour effects shared by the preview player and the exporter. */
    fun colorEffects(filter: Filter, strength: Float, adjust: Adjust): List<Effect> {
        val out = mutableListOf<Effect>()
        val s = strength.coerceIn(0f, 1f)
        when (filter) {
            Filter.NONE -> {}
            Filter.BW -> out += ColorMatrixEffect(
                lerpMatrix(mix3(.299f, .587f, .114f, .299f, .587f, .114f, .299f, .587f, .114f), s)
            )
            Filter.VINTAGE -> out += ColorMatrixEffect(
                lerpMatrix(mix3(.393f, .769f, .189f, .349f, .686f, .168f, .272f, .534f, .131f), s)
            )
            Filter.VIVID -> {
                out += HslAdjustment.Builder().adjustSaturation(35f * s).build()
                out += Contrast(0.15f * s)
            }
            Filter.WARM -> out += ColorMatrixEffect(
                lerpMatrix(mix3(1.15f, 0f, 0f, 0f, 1.03f, 0f, 0f, 0f, 0.85f), s)
            )
            Filter.COOL -> out += ColorMatrixEffect(
                lerpMatrix(mix3(0.88f, 0f, 0f, 0f, 1.0f, 0f, 0f, 0f, 1.15f), s)
            )
            Filter.FADE -> {
                out += Contrast(-0.25f * s)
                out += Brightness(0.06f * s)
                out += HslAdjustment.Builder().adjustSaturation(-25f * s).build()
            }
            Filter.DRAMA -> {
                out += Contrast(0.35f * s)
                out += HslAdjustment.Builder().adjustSaturation(-30f * s).build()
            }
            Filter.INVERT -> out += RgbFilter.createInvertedFilter()
        }
        if (adjust.brightness != 0f) out += Brightness(adjust.brightness)
        if (adjust.contrast != 0f) out += Contrast(adjust.contrast)
        if (adjust.saturation != 0f || adjust.hue != 0f) {
            out += HslAdjustment.Builder()
                .adjustSaturation(adjust.saturation)
                .adjustHue(adjust.hue)
                .build()
        }
        if (adjust.warmth != 0f) {
            val w = adjust.warmth * 0.2f
            out += ColorMatrixEffect(mix3(1f + w, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f - w))
        }
        return out
    }

    fun speedAudio(speed: Float): AudioProcessor = SonicAudioProcessor().apply { setSpeed(speed) }

    fun volumeAudio(volume: Float): AudioProcessor = ChannelMixingAudioProcessor().apply {
        for (n in 1..6) putChannelMixingMatrix(ChannelMixingMatrix.create(n, n).scaleBy(volume))
    }
}
