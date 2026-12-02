package com.cutstudio.editor.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.cutstudio.editor.R
import com.cutstudio.editor.media.MediaTools
import com.cutstudio.editor.media.PreviewController
import com.cutstudio.editor.model.Overlay
import com.cutstudio.editor.model.OverlayKind
import com.cutstudio.editor.model.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun PreviewArea(
    project: Project,
    preview: PreviewController,
    timeMs: Long,
    selection: Selection,
    vm: EditorViewModel,
    onAddMedia: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.padding(8.dp), contentAlignment = Alignment.Center) {
        if (project.clips.isEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = onAddMedia,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Filled.Add, null)
                    Text("  پروژه‌ی جدید: افزودن ویدیو یا عکس")
                }
                Spacer(Modifier.height(10.dp))
                Text("ویدیوها و عکس‌های خود را از گالری انتخاب کنید", color = Color.Gray)
            }
            return@BoxWithConstraints
        }
        val aspect = project.aspect()
        val boxAspect = maxWidth.value / max(1f, maxHeight.value)
        BoxWithConstraints(
            Modifier
                .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < boxAspect)
                .background(Color.Black)
                .clipToBounds()
        ) {
            val density = LocalDensity.current
            val cw = constraints.maxWidth.toFloat()
            val ch = constraints.maxHeight.toFloat()

            val (index, local) = project.locate(timeMs)
            val clip = project.clips.getOrNull(index)
            val rot = clip?.rotation ?: 0
            val fit = if (rot % 180 != 0) min(cw / ch, ch / cw) else 1f

            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.player_view, null) as PlayerView).apply {
                        player = preview.player
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = rot.toFloat()
                        scaleX = fit * (if (clip?.flipH == true) -1f else 1f)
                        scaleY = fit * (if (clip?.flipV == true) -1f else 1f)
                    },
            )

            // Fade preview
            if (clip != null && (clip.fadeIn || clip.fadeOut)) {
                var f = 1f
                if (clip.fadeIn) f = min(f, local / 600f)
                if (clip.fadeOut) f = min(f, (clip.outDurationMs - local) / 600f)
                f = f.coerceIn(0f, 1f)
                if (f < 1f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - f)))
            }

            // Tap on empty canvas clears overlay selection
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = true)
                            if (vm.selection.value is Selection.OverlaySel) vm.select(Selection.None)
                        }
                    }
            )

            project.overlays.forEach { o ->
                val selected = selection is Selection.OverlaySel && selection.id == o.id
                if (timeMs in o.startMs until o.endMs || selected) {
                    OverlayView(o, selected, cw, ch, density.density, vm)
                }
            }
        }
    }
}

@Composable
private fun OverlayView(o: Overlay, selected: Boolean, cw: Float, ch: Float, density: Float, vm: EditorViewModel) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, o.imageUri) {
        val u = o.imageUri
        value = if (o.kind == OverlayKind.IMAGE && u != null) {
            withContext(Dispatchers.IO) { runCatching { MediaTools.loadBitmap(context, u, 1024) }.getOrNull() }
        } else null
    }
    Box(
        Modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val cx = (o.x + 1f) / 2f * cw
                    val cy = (o.y + 1f) / 2f * ch
                    p.place((cx - p.width / 2f).roundToInt(), (cy - p.height / 2f).roundToInt())
                }
            }
            .pointerInput(o.id, cw, ch) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    vm.select(Selection.OverlaySel(o.id))
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val rotation = event.calculateRotation()
                        val pan = event.calculatePan()
                        if (zoom != 1f || rotation != 0f || pan != Offset.Zero) {
                            vm.updateOverlay(o.id, liveEdit = true) {
                                it.copy(
                                    x = (it.x + pan.x * 2f / cw).coerceIn(-1f, 1f),
                                    y = (it.y + pan.y * 2f / ch).coerceIn(-1f, 1f),
                                    size = (it.size * zoom).coerceIn(0.02f, 0.8f),
                                    rotation = it.rotation + rotation,
                                )
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    vm.commit()
                }
            }
            .graphicsLayer {
                rotationZ = o.rotation
                alpha = o.opacity
            }
            .then(if (selected) Modifier.border(1.5.dp, Color.White) else Modifier)
    ) {
        val sizePx = o.size * ch
        when (o.kind) {
            OverlayKind.TEXT -> {
                Text(
                    o.text,
                    color = Color(o.color),
                    fontSize = with(LocalDensity.current) { sizePx.toSp() },
                    fontWeight = if (o.bold) FontWeight.Bold else FontWeight.Normal,
                    lineHeight = with(LocalDensity.current) { (sizePx * 1.15f).toSp() },
                    modifier = Modifier
                        .background(if (o.background != 0) Color(o.background) else Color.Transparent),
                )
            }
            OverlayKind.IMAGE -> {
                val b = bmp
                if (b != null) {
                    val hDp = (sizePx / density).dp
                    val wDp = (sizePx * b.width / b.height.coerceAtLeast(1) / density).dp
                    Image(b.asImageBitmap(), null, Modifier.size(wDp, hDp))
                } else {
                    Box(Modifier.size((sizePx / density).dp).background(Color.DarkGray))
                }
            }
        }
    }
}
