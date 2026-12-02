@file:Suppress("UnsafeOptInUsageError")

package com.cutstudio.editor.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.cutstudio.editor.model.AudioTrack
import com.cutstudio.editor.model.Project

/**
 * Plays the project: the main track is one ExoPlayer playlist of clipped items, music and
 * voice-overs are extra players kept in sync. Per-clip speed and volume are applied when
 * playback moves from one clip to the next.
 */
class PreviewController(private val context: Context) {

    val player: ExoPlayer = ExoPlayer.Builder(context).build()
    private val audioPlayers = mutableMapOf<String, ExoPlayer>()
    private var project = Project()
    private var clipsKey: List<Any> = emptyList()
    private var effectsKey: Any? = null
    private var appliedIndex = -1

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                audioPlayers.values.forEach { it.playWhenReady = isPlaying }
                if (isPlaying) syncAudio()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                applyClipParams()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) audioPlayers.values.forEach { it.pause() }
            }
        })
    }

    fun update(p: Project) {
        val oldTime = currentTimeMs()
        project = p
        val key = p.clips.map { listOf(it.uri, it.trimStartMs, it.trimEndMs, it.imageDurationMs, it.isImage) }
        if (key != clipsKey) {
            clipsKey = key
            val wasPlaying = player.isPlaying
            player.setMediaItems(p.clips.map { Exporter.mediaItem(it) })
            player.prepare()
            if (p.clips.isNotEmpty()) seekTo(oldTime.coerceAtMost(p.durationMs - 1).coerceAtLeast(0))
            player.playWhenReady = wasPlaying
        }
        val fx = listOf(p.filter, p.filterStrength, p.adjust)
        if (fx != effectsKey) {
            effectsKey = fx
            try {
                player.setVideoEffects(EffectFactory.colorEffects(p.filter, p.filterStrength, p.adjust))
            } catch (_: Exception) {
            }
        }
        updateAudioPlayers(p.audios)
        appliedIndex = -1
        applyClipParams()
    }

    private fun updateAudioPlayers(tracks: List<AudioTrack>) {
        val ids = tracks.map { it.id }.toSet()
        audioPlayers.keys.filter { it !in ids }.forEach { audioPlayers.remove(it)?.release() }
        tracks.forEach { t ->
            val ap = audioPlayers.getOrPut(t.id) {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(t.uri))
                    repeatMode = Player.REPEAT_MODE_ONE
                    prepare()
                    seekTo(currentTimeMs())
                    playWhenReady = player.isPlaying
                }
            }
            ap.volume = t.volume.coerceIn(0f, 1f)
        }
    }

    private fun applyClipParams() {
        val i = player.currentMediaItemIndex
        val clip = project.clips.getOrNull(i) ?: return
        if (i == appliedIndex) return
        appliedIndex = i
        val speed = if (clip.isImage) 1f else clip.speed
        player.playbackParameters = PlaybackParameters(speed)
        player.volume = clip.volume.coerceIn(0f, 1f)
    }

    /** Position on the project timeline (output time, after speed changes). */
    fun currentTimeMs(): Long {
        val i = player.currentMediaItemIndex
        val clip = project.clips.getOrNull(i) ?: return 0
        val pos = player.currentPosition
        val local = if (clip.isImage) pos else (pos / clip.speed).toLong()
        return project.clipStartMs(i) + local.coerceAtMost(clip.outDurationMs)
    }

    fun seekTo(timeMs: Long) {
        val (i, local) = project.locate(timeMs)
        if (i < 0) return
        val clip = project.clips[i]
        val media = if (clip.isImage) local else (local * clip.speed).toLong()
        player.seekTo(i, media)
        appliedIndex = -1
        applyClipParams()
        syncAudio(timeMs)
    }

    private fun syncAudio(timeMs: Long = currentTimeMs()) {
        project.audios.forEach { t ->
            val ap = audioPlayers[t.id] ?: return@forEach
            val d = if (t.durationMs > 0) t.durationMs else ap.duration.coerceAtLeast(1)
            ap.seekTo(timeMs % d)
        }
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED || currentTimeMs() >= project.durationMs - 30) seekTo(0)
            player.play()
        }
    }

    fun pause() = player.pause()

    fun release() {
        player.release()
        audioPlayers.values.forEach { it.release() }
        audioPlayers.clear()
    }
}
