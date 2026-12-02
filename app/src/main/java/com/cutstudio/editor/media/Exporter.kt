@file:Suppress("UnsafeOptInUsageError")

package com.cutstudio.editor.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.cutstudio.editor.model.Clip
import com.cutstudio.editor.model.OverlayKind
import com.cutstudio.editor.model.Project
import java.io.File
import java.io.FileInputStream
import kotlin.math.roundToInt

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Int) : ExportState
    data class Done(val file: File, val savedTo: String) : ExportState
    data class Failed(val message: String) : ExportState
}

class Exporter(private val context: Context) {

    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Must be called on the main thread. [bitmaps] holds decoded image stickers by overlay id. */
    fun start(project: Project, bitmaps: Map<String, Bitmap>, onState: (ExportState) -> Unit) {
        cancel()
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "CutStudio_${System.currentTimeMillis()}.mp4")

        val composition = try {
            buildComposition(project, bitmaps)
        } catch (e: Exception) {
            onState(ExportState.Failed(e.message ?: e.toString())); return
        }

        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacksAndMessages(null)
                    val saved = try { saveToGallery(out) } catch (e: Exception) { "" }
                    onState(ExportState.Done(out, saved))
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    handler.removeCallbacksAndMessages(null)
                    onState(
                        ExportState.Failed(
                            "${exportException.errorCodeName}: ${exportException.message ?: ""}"
                        )
                    )
                }
            })
            .build()
        transformer = t
        onState(ExportState.Running(0))
        t.start(composition, out.absolutePath)

        val holder = ProgressHolder()
        handler.post(object : Runnable {
            override fun run() {
                val cur = transformer ?: return
                if (cur.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onState(ExportState.Running(holder.progress))
                }
                handler.postDelayed(this, 300)
            }
        })
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel()
        transformer = null
    }

    private fun buildComposition(p: Project, bitmaps: Map<String, Bitmap>): Composition {
        require(p.clips.isNotEmpty()) { "هیچ کلیپی وجود ندارد" }
        val (outW, outH) = p.outputSize()
        val color = EffectFactory.colorEffects(p.filter, p.filterStrength, p.adjust)

        val videoItems = p.clips.mapIndexed { i, clip ->
            val clipStartUs = p.clipStartMs(i) * 1000
            val video = mutableListOf<Effect>()
            val audio = mutableListOf<AudioProcessor>()

            if (!clip.isImage && clip.speed != 1f) {
                video += SpeedChangeEffect(clip.speed)
                audio += EffectFactory.speedAudio(clip.speed)
            }
            if (clip.volume != 1f) audio += EffectFactory.volumeAudio(clip.volume)

            EffectFactory.transform(clip.rotation, clip.flipH, clip.flipV)?.let { video += it }
            video += color
            video += Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT)
            if (clip.fadeIn || clip.fadeOut) {
                video += FadeEffect(clip.outDurationMs * 1000, clip.fadeIn, clip.fadeOut)
            }
            overlaysFor(p, clip, clipStartUs, outH, bitmaps)?.let { video += it }

            val builder = EditedMediaItem.Builder(mediaItem(clip))
                .setEffects(Effects(audio, video))
            if (clip.isImage) builder.setFrameRate(30)
            builder.build()
        }

        val sequences = mutableListOf(EditedMediaItemSequence(videoItems, false))
        p.audios.forEach { track ->
            val effects = if (track.volume != 1f) {
                Effects(listOf(EffectFactory.volumeAudio(track.volume)), emptyList())
            } else Effects.EMPTY
            val item = EditedMediaItem.Builder(MediaItem.fromUri(track.uri))
                .setRemoveVideo(true)
                .setEffects(effects)
                .build()
            // Looping audio sequences are cut to the length of the video automatically.
            sequences += EditedMediaItemSequence(listOf(item), true)
        }

        return Composition.Builder(sequences)
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    private fun overlaysFor(
        p: Project, clip: Clip, clipStartUs: Long, outH: Int, bitmaps: Map<String, Bitmap>,
    ): OverlayEffect? {
        val clipEndUs = clipStartUs + clip.outDurationMs * 1000
        val clock = ClipClock(clipStartUs)
        val list = mutableListOf<TextureOverlay>()
        for (o in p.overlays) {
            val s = o.startMs * 1000
            val e = o.endMs * 1000
            if (e <= clipStartUs || s >= clipEndUs) continue
            val visible = StaticOverlaySettings.Builder()
                // Overlay anchor: -1..1 with +y up; our model uses +y down.
                .setBackgroundFrameAnchor(o.x, -o.y)
                .setRotationDegrees(-o.rotation)
                .setAlphaScale(o.opacity)
                .build()
            val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
            when (o.kind) {
                OverlayKind.TEXT -> {
                    val text = EffectFactory.styledText(
                        o.text, o.color, o.background, o.bold, (o.size * outH).roundToInt()
                    )
                    list += TimedTextOverlay(text, clock, s, e, visible, hidden)
                }
                OverlayKind.IMAGE -> {
                    val src = bitmaps[o.id] ?: continue
                    val h = (o.size * outH).roundToInt().coerceAtLeast(8)
                    val w = (src.width * h.toFloat() / src.height).roundToInt().coerceAtLeast(8)
                    val scaled = Bitmap.createScaledBitmap(src, w, h, true)
                    list += TimedBitmapOverlay(scaled, clock, s, e, visible, hidden)
                }
            }
        }
        return if (list.isEmpty()) null else OverlayEffect(list)
    }

    private fun saveToGallery(file: File): String {
        val name = file.name
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CutStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return ""
            resolver.openOutputStream(uri)?.use { os -> FileInputStream(file).use { it.copyTo(os) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Movies/CutStudio/$name"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "").apply { mkdirs() }
            val dest = File(dir, name)
            file.copyTo(dest, overwrite = true)
            return dest.absolutePath
        }
    }

    fun shareUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    companion object {
        fun mediaItem(clip: Clip): MediaItem {
            val b = MediaItem.Builder().setUri(clip.uri)
            if (clip.isImage) {
                b.setImageDurationMs(clip.imageDurationMs)
                b.setMimeType(clip.mimeType ?: MimeTypes.IMAGE_JPEG)
            } else {
                b.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs)
                        .build()
                )
            }
            return b.build()
        }
    }
}
