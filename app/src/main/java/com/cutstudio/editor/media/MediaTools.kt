package com.cutstudio.editor.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.LruCache
import com.cutstudio.editor.model.AudioTrack
import com.cutstudio.editor.model.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object MediaTools {

    private val thumbCache = LruCache<String, Bitmap>(120)

    suspend fun probeClip(context: Context, uri: Uri): Clip? = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri) ?: ""
        try {
            if (mime.startsWith("image/")) {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                Clip(
                    uri = uri, isImage = true, mimeType = mime, sourceDurationMs = 3000,
                    width = opts.outWidth.coerceAtLeast(1), height = opts.outHeight.coerceAtLeast(1),
                )
            } else {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
                    var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot % 180 != 0) { val t = w; w = h; h = t }
                    if (dur <= 0) null
                    else Clip(uri = uri, isImage = false, mimeType = mime, sourceDurationMs = dur, width = w, height = h)
                } finally {
                    r.release()
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun probeAudio(context: Context, uri: Uri, voiceover: Boolean = false): AudioTrack? =
        withContext(Dispatchers.IO) {
            try {
                val r = MediaMetadataRetriever()
                val dur = try {
                    r.setDataSource(context, uri)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally { r.release() }
                AudioTrack(uri = uri, name = displayName(context, uri), durationMs = dur, isVoiceover = voiceover)
            } catch (e: Exception) {
                null
            }
        }

    fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment ?: "audio"
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "audio"
        } catch (e: Exception) { "audio" }
    }

    suspend fun thumbnail(context: Context, uri: Uri, isImage: Boolean, timeMs: Long): Bitmap? =
        withContext(Dispatchers.IO) {
            val key = "$uri@${timeMs / 500}"
            thumbCache.get(key)?.let { return@withContext it }
            val bmp = try {
                if (isImage) loadBitmap(context, uri, 200)
                else {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(context, uri)
                        val f = if (Build.VERSION.SDK_INT >= 27) {
                            r.getScaledFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 200, 200)
                        } else r.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        f
                    } finally { r.release() }
                }
            } catch (e: Exception) { null }
            bmp?.also { thumbCache.put(key, it) }
        }

    /** Decodes an image, downsampled so its longest side is about [maxSide]. */
    fun loadBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
    }
}

/** Records a voice-over to an .m4a file. */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    var file: File? = null
        private set

    fun start(): Boolean {
        val dir = File(context.filesDir, "voice").apply { mkdirs() }
        val f = File(dir, "voice_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = f
            true
        } catch (e: Exception) {
            r.release()
            false
        }
    }

    fun stop(): File? {
        val r = recorder ?: return null
        recorder = null
        return try {
            r.stop(); file
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }
}
