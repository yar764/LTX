package com.cutstudio.editor.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cutstudio.editor.media.MediaTools
import com.cutstudio.editor.media.PreviewController
import com.cutstudio.editor.model.Clip
import com.cutstudio.editor.model.OverlayKind
import com.cutstudio.editor.model.Project
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * CapCut-style timeline: the playhead stays in the centre and the tracks scroll beneath it.
 * Scrolling by hand scrubs the video; during playback the tracks follow the player.
 */
@Composable
fun Timeline(
    project: Project,
    preview: PreviewController,
    timeMs: Long,
    playing: Boolean,
    selection: Selection,
    vm: EditorViewModel,
    onAddMedia: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    val dpPerSec = 56.dp * zoom
    val density = LocalDensity.current
    val pxPerMs = with(density) { dpPerSec.toPx() } / 1000f
    val scroll = rememberScrollState()
    val currentPxPerMs by rememberUpdatedState(pxPerMs)

    // Follow playback / external seeks.
    LaunchedEffect(timeMs, pxPerMs) {
        if (!scroll.isScrollInProgress) scroll.scrollTo((timeMs * pxPerMs).roundToInt())
    }
    // Hand scrolling scrubs.
    LaunchedEffect(Unit) {
        snapshotFlow { scroll.value }.collect { v ->
            if (scroll.isScrollInProgress) {
                preview.pause()
                preview.seekTo((v / currentPxPerMs).toLong())
            }
        }
    }

    fun w(ms: Long): Dp = with(density) { (ms * pxPerMs).toDp() }

    BoxWithConstraints(modifier.fillMaxWidth().background(Panel)) {
        val half = maxWidth / 2
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(scroll).padding(vertical = 8.dp)) {
                Spacer(Modifier.width(half))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TimeRuler(project.durationMs, ::w)
                    // Main video track
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        project.clips.forEach { c ->
                            val sel = selection is Selection.ClipSel && selection.id == c.id
                            ClipTile(c, w(c.outDurationMs), sel) {
                                vm.select(if (sel) Selection.None else Selection.ClipSel(c.id))
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color.White)
                                .clickable { onAddMedia() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Add, "افزودن", tint = Color.Black) }
                    }
                    // Overlay lanes (text / stickers)
                    val lanes = remember(project.overlays) { assignLanes(project.overlays.map { it.startMs to it.endMs }) }
                    val laneCount = (lanes.maxOrNull() ?: -1) + 1
                    for (lane in 0 until laneCount) {
                        Box(Modifier.height(26.dp).width(w(project.durationMs))) {
                            project.overlays.forEachIndexed { i, o ->
                                if (lanes[i] != lane) return@forEachIndexed
                                val sel = selection is Selection.OverlaySel && selection.id == o.id
                                val color = if (o.kind == OverlayKind.IMAGE) StickerColor else TextColor
                                TrackBar(
                                    label = if (o.kind == OverlayKind.IMAGE) "🖼 تصویر" else o.text,
                                    color = color, selected = sel,
                                    modifier = Modifier.offset(x = w(o.startMs)).width(w(o.endMs - o.startMs)),
                                ) { vm.select(if (sel) Selection.None else Selection.OverlaySel(o.id)) }
                            }
                        }
                    }
                    // Audio tracks
                    project.audios.forEach { a ->
                        val sel = selection is Selection.AudioSel && selection.id == a.id
                        TrackBar(
                            label = a.name,
                            color = if (a.isVoiceover) VoiceColor else MusicColor,
                            selected = sel,
                            icon = if (a.isVoiceover) Icons.Filled.Mic else Icons.Filled.MusicNote,
                            modifier = Modifier.width(w(project.durationMs)),
                        ) { vm.select(if (sel) Selection.None else Selection.AudioSel(a.id)) }
                    }
                }
                Spacer(Modifier.width(half))
            }
        }
        // Playhead
        Box(
            Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxHeight().background(Color.White)
        )
        Row(Modifier.align(Alignment.BottomEnd)) {
            IconButton(onClick = { zoom = (zoom / 1.5f).coerceAtLeast(0.15f) }) {
                Icon(Icons.Filled.ZoomOut, "کوچک‌نمایی", tint = Color.Gray)
            }
            IconButton(onClick = { zoom = (zoom * 1.5f).coerceAtMost(8f) }) {
                Icon(Icons.Filled.ZoomIn, "بزرگ‌نمایی", tint = Color.Gray)
            }
        }
    }
}

private fun assignLanes(ranges: List<Pair<Long, Long>>): List<Int> {
    val laneEnds = mutableListOf<Long>()
    val order = ranges.indices.sortedBy { ranges[it].first }
    val result = IntArray(ranges.size)
    for (i in order) {
        val (s, e) = ranges[i]
        var lane = laneEnds.indexOfFirst { it <= s }
        if (lane < 0) { laneEnds += e; lane = laneEnds.lastIndex } else laneEnds[lane] = e
        result[i] = lane
    }
    return result.toList()
}

@Composable
private fun TimeRuler(durationMs: Long, w: (Long) -> Dp) {
    val stepMs = 1000L
    val n = (durationMs / stepMs).toInt()
    Box(Modifier.height(14.dp).width(w(durationMs))) {
        for (k in 0..n) {
            if (k % 2 == 0) {
                Text(
                    fmtTime(k * stepMs), fontSize = 9.sp, color = Color.Gray,
                    modifier = Modifier.offset(x = w(k * stepMs)),
                )
            }
        }
    }
}

@Composable
private fun ClipTile(c: Clip, width: Dp, selected: Boolean, onClick: () -> Unit) {
    val thumbW = 44.dp
    val count = ceil(width.value / thumbW.value).toInt().coerceIn(1, 14)
    Box(
        Modifier
            .width(width)
            .height(52.dp)
            .padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.DarkGray)
            .then(if (selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
            .clickable(onClick = onClick)
    ) {
        Row(Modifier.fillMaxSize()) {
            val span = c.trimEndMs - c.trimStartMs
            for (k in 0 until count) {
                val t = if (c.isImage) 0L else c.trimStartMs + span * k / count
                Thumb(c, t, Modifier.weight(1f).fillMaxHeight())
            }
        }
        val badges = buildList {
            if (!c.isImage && c.speed != 1f) add("${"%.2f".format(c.speed).trimEnd('0').trimEnd('.')}x")
            if (c.volume == 0f) add("🔇")
            if (c.fadeIn || c.fadeOut) add("◐")
        }
        if (badges.isNotEmpty()) {
            Text(
                badges.joinToString(" "), fontSize = 10.sp, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0x99000000)).padding(horizontal = 3.dp),
            )
        }
        Text(
            fmtTime(c.outDurationMs), fontSize = 9.sp, color = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 3.dp),
        )
    }
}

@Composable
private fun Thumb(c: Clip, timeMs: Long, modifier: Modifier) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, c.uri, timeMs) {
        value = MediaTools.thumbnail(context, c.uri, c.isImage, timeMs)
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(Color(0xFF2A2A2E)))
    }
}

@Composable
private fun TrackBar(
    label: String,
    color: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(26.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(color)
            .then(if (selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(5.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(14.dp))
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}
