@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.cutstudio.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cutstudio.editor.media.VoiceRecorder
import com.cutstudio.editor.model.Adjust
import com.cutstudio.editor.model.Canvas
import com.cutstudio.editor.model.Filter
import com.cutstudio.editor.model.Project
import kotlinx.coroutines.delay
import android.net.Uri

enum class PanelType(val title: String) {
    SPEED("سرعت"), VOLUME("صدای کلیپ"), TRIM("برش"), IMAGE_DUR("مدت نمایش عکس"), FADE("محو ورود/خروج"),
    TEXT_EDIT("ویرایش متن"), TEXT_STYLE("سبک"), TIMING("زمان نمایش"),
    FILTER("فیلترها"), ADJUST("تنظیم رنگ"), CANVAS("بوم و کیفیت"),
    STICKERS("استیکر"), AUDIO_VOL("صدای ترک"), RECORD("ضبط صدا"),
}

private val Palette = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFF2D55, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759,
    0xFF2EE6D6, 0xFF007AFF, 0xFF5856D6, 0xFFAF52DE, 0xFFFF6B9A, 0xFF8E8E93,
).map { it.toInt() }

private val Emojis = listOf(
    "😂", "😍", "🔥", "❤️", "👍", "😎", "🎉", "✨", "💯", "😭", "🤯", "🥳",
    "👀", "💥", "⭐", "🌈", "☀️", "🌙", "🎵", "📍", "✅", "❌", "➡️", "⬇️",
    "💪", "🙏", "👏", "🤣", "😱", "🤔", "💡", "🎬", "📸", "🚀", "🏆", "💰",
)

@Composable
fun PanelHost(
    type: PanelType,
    project: Project,
    selection: Selection,
    vm: EditorViewModel,
    onClose: () -> Unit,
    onPickStickerImage: () -> Unit,
    onVoiceRecorded: (Uri) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(type.title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.commit(); onClose() }) {
                Icon(Icons.Filled.Check, "تأیید", tint = Accent)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val clip = (selection as? Selection.ClipSel)?.let { s -> project.clips.firstOrNull { it.id == s.id } }
            val overlay = (selection as? Selection.OverlaySel)?.let { s -> project.overlays.firstOrNull { it.id == s.id } }
            val audio = (selection as? Selection.AudioSel)?.let { s -> project.audios.firstOrNull { it.id == s.id } }
            when (type) {
                PanelType.SPEED -> clip?.let { c ->
                    LabeledSlider("سرعت", c.speed, 0.25f..4f, "%.2fx".format(c.speed)) { v ->
                        vm.updateClip(c.id, true) { it.copy(speed = (v * 20).toInt() / 20f) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.5f, 1f, 1.5f, 2f, 3f).forEach { s ->
                            FilterChip(selected = c.speed == s, onClick = { vm.updateClip(c.id) { it.copy(speed = s) } },
                                label = { Text("${s}x") })
                        }
                    }
                }
                PanelType.VOLUME -> clip?.let { c ->
                    LabeledSlider("بلندی صدا", c.volume, 0f..2f, "${(c.volume * 100).toInt()}%") { v ->
                        vm.updateClip(c.id, true) { it.copy(volume = (v * 20).toInt() / 20f) }
                    }
                    TextButton(onClick = { vm.updateClip(c.id) { it.copy(volume = if (it.volume == 0f) 1f else 0f) } }) {
                        Text(if (c.volume == 0f) "روشن کردن صدا" else "بی‌صدا کردن کلیپ", color = Teal)
                    }
                    Hint("بیش از ۱۰۰٪ فقط در خروجی نهایی شنیده می‌شود.")
                }
                PanelType.TRIM -> clip?.let { c ->
                    if (c.isImage) Hint("برای عکس از «مدت نمایش» استفاده کنید.") else {
                        Text("${fmtTime(c.trimStartMs)} → ${fmtTime(c.trimEndMs)}  (${fmtTime(c.trimEndMs - c.trimStartMs)})", color = Color.LightGray)
                        RangeSlider(
                            value = c.trimStartMs.toFloat()..c.trimEndMs.toFloat(),
                            onValueChange = { r ->
                                val s = r.start.toLong()
                                val e = r.endInclusive.toLong()
                                if (e - s >= 300) vm.updateClip(c.id, true) { it.copy(trimStartMs = s, trimEndMs = e) }
                            },
                            valueRange = 0f..c.sourceDurationMs.toFloat(),
                            onValueChangeFinished = { vm.commit() },
                        )
                    }
                }
                PanelType.IMAGE_DUR -> clip?.let { c ->
                    LabeledSlider("مدت", c.imageDurationMs / 1000f, 0.5f..15f, "%.1f ثانیه".format(c.imageDurationMs / 1000f)) { v ->
                        vm.updateClip(c.id, true) { it.copy(imageDurationMs = (v * 10).toLong() * 100) }
                    }
                }
                PanelType.FADE -> clip?.let { c ->
                    SwitchRow("محو شدن در شروع (Fade in)", c.fadeIn) { b -> vm.updateClip(c.id) { it.copy(fadeIn = b) } }
                    SwitchRow("محو شدن در پایان (Fade out)", c.fadeOut) { b -> vm.updateClip(c.id) { it.copy(fadeOut = b) } }
                }
                PanelType.TEXT_EDIT -> overlay?.let { o ->
                    OutlinedTextField(
                        value = o.text,
                        onValueChange = { t -> vm.updateOverlay(o.id, true) { it.copy(text = t) } },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                }
                PanelType.TEXT_STYLE -> overlay?.let { o ->
                    Text("رنگ", color = Color.LightGray)
                    ColorRow(o.color, includeNone = false) { col -> vm.updateOverlay(o.id) { it.copy(color = col) } }
                    Text("پس‌زمینه", color = Color.LightGray)
                    ColorRow(o.background, includeNone = true) { col ->
                        vm.updateOverlay(o.id) { it.copy(background = if (col == 0) 0 else (col and 0x00FFFFFF) or (0xCC shl 24)) }
                    }
                    SwitchRow("ضخیم (Bold)", o.bold) { b -> vm.updateOverlay(o.id) { it.copy(bold = b) } }
                    LabeledSlider("اندازه", o.size, 0.02f..0.4f, "${(o.size * 100).toInt()}") { v ->
                        vm.updateOverlay(o.id, true) { it.copy(size = v) }
                    }
                    LabeledSlider("شفافیت", o.opacity, 0.1f..1f, "${(o.opacity * 100).toInt()}%") { v ->
                        vm.updateOverlay(o.id, true) { it.copy(opacity = v) }
                    }
                    LabeledSlider("چرخش", o.rotation, -180f..180f, "${o.rotation.toInt()}°") { v ->
                        vm.updateOverlay(o.id, true) { it.copy(rotation = v) }
                    }
                }
                PanelType.TIMING -> overlay?.let { o ->
                    val total = project.durationMs.coerceAtLeast(1000).toFloat()
                    Text("${fmtTime(o.startMs)} → ${fmtTime(o.endMs)}", color = Color.LightGray)
                    RangeSlider(
                        value = o.startMs.toFloat().coerceAtMost(total)..o.endMs.toFloat().coerceAtMost(total),
                        onValueChange = { r ->
                            val s = r.start.toLong(); val e = r.endInclusive.toLong()
                            if (e - s >= 200) vm.updateOverlay(o.id, true) { it.copy(startMs = s, endMs = e) }
                        },
                        valueRange = 0f..total,
                        onValueChangeFinished = { vm.commit() },
                    )
                    TextButton(onClick = { vm.updateOverlay(o.id) { it.copy(startMs = 0, endMs = project.durationMs) } }) {
                        Text("نمایش در کل ویدیو", color = Teal)
                    }
                }
                PanelType.FILTER -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(Filter.entries) { f ->
                            FilterChip(selected = project.filter == f,
                                onClick = { vm.edit { it.copy(filter = f) } },
                                label = { Text(f.label) })
                        }
                    }
                    if (project.filter != Filter.NONE) {
                        LabeledSlider("شدت", project.filterStrength, 0f..1f, "${(project.filterStrength * 100).toInt()}%") { v ->
                            vm.live { it.copy(filterStrength = v) }
                        }
                    }
                    Hint("فیلتر روی کل ویدیو اعمال می‌شود.")
                }
                PanelType.ADJUST -> {
                    val a = project.adjust
                    fun set(f: (Adjust) -> Adjust) = vm.live { it.copy(adjust = f(it.adjust)) }
                    LabeledSlider("روشنایی", a.brightness, -0.6f..0.6f, pct(a.brightness / 0.6f)) { v -> set { it.copy(brightness = v) } }
                    LabeledSlider("کنتراست", a.contrast, -0.8f..0.8f, pct(a.contrast / 0.8f)) { v -> set { it.copy(contrast = v) } }
                    LabeledSlider("اشباع رنگ", a.saturation, -100f..100f, pct(a.saturation / 100f)) { v -> set { it.copy(saturation = v) } }
                    LabeledSlider("دما (گرم/سرد)", a.warmth, -1f..1f, pct(a.warmth)) { v -> set { it.copy(warmth = v) } }
                    LabeledSlider("ته‌رنگ (Hue)", a.hue, -180f..180f, "${a.hue.toInt()}°") { v -> set { it.copy(hue = v) } }
                    TextButton(onClick = { vm.edit { it.copy(adjust = Adjust()) } }) { Text("بازنشانی", color = Teal) }
                }
                PanelType.CANVAS -> {
                    Text("نسبت تصویر", color = Color.LightGray)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Canvas.entries.forEach { c ->
                            FilterChip(selected = project.canvas == c, onClick = { vm.edit { it.copy(canvas = c) } },
                                label = { Text(c.label) })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("کیفیت خروجی", color = Color.LightGray)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(480 to "480p", 720 to "720p", 1080 to "1080p", 1440 to "2K").forEach { (r, l) ->
                            FilterChip(selected = project.resolution == r, onClick = { vm.edit { it.copy(resolution = r) } },
                                label = { Text(l) })
                        }
                    }
                    val (w, h) = project.outputSize()
                    Hint("اندازه‌ی خروجی: $w × $h")
                }
                PanelType.STICKERS -> {
                    Button(onClick = onPickStickerImage, colors = ButtonDefaults.buttonColors(containerColor = Card)) {
                        Icon(Icons.Filled.Image, null); Text("  تصویر از گالری (لوگو، PNG)")
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Emojis.forEach { e ->
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable {
                                    vm.addSticker(currentTimeHolder.value, e); onClose()
                                },
                                contentAlignment = Alignment.Center,
                            ) { Text(e, fontSize = 26.sp) }
                        }
                    }
                }
                PanelType.AUDIO_VOL -> audio?.let { a ->
                    LabeledSlider("بلندی صدا", a.volume, 0f..2f, "${(a.volume * 100).toInt()}%") { v ->
                        vm.updateAudio(a.id, true) { it.copy(volume = (v * 20).toInt() / 20f) }
                    }
                    Hint("موسیقی به‌طور خودکار تکرار و به اندازه‌ی ویدیو بریده می‌شود.")
                }
                PanelType.RECORD -> RecorderPanel(onVoiceRecorded)
            }
        }
    }
}

/** Lets the sticker grid insert at the playhead without threading time through every call. */
val currentTimeHolder = mutableLongStateOf(0L)

private fun pct(f: Float) = "${(f * 100).toInt()}"

@Composable
private fun RecorderPanel(onDone: (Uri) -> Unit) {
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(recording) {
        val start = System.currentTimeMillis()
        while (recording) { elapsed = System.currentTimeMillis() - start; delay(200) }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (recording) "در حال ضبط… ${fmtTime(elapsed)}" else "برای ضبط صدای روی ویدیو دکمه را بزنید", color = Color.LightGray)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Accent).clickable {
                if (!recording) {
                    recording = recorder.start()
                } else {
                    recording = false
                    recorder.stop()?.let { onDone(Uri.fromFile(it)) }
                }
            },
            contentAlignment = Alignment.Center,
        ) { Icon(if (recording) Icons.Filled.Stop else Icons.Filled.Mic, null, tint = Color.White) }
        Spacer(Modifier.height(8.dp))
        Hint("صدای ضبط‌شده از ابتدای ویدیو پخش می‌شود.")
    }
}

@Composable
fun LabeledSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.LightGray, fontSize = 13.sp, modifier = Modifier.width(92.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            valueRange = range, modifier = Modifier.weight(1f),
        )
        Text(valueText, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(64.dp).padding(start = 6.dp))
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Color.White, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ColorRow(selected: Int, includeNone: Boolean, onPick: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        if (includeNone) item {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color.DarkGray)
                    .then(if (selected == 0) Modifier.border(2.dp, Accent, CircleShape) else Modifier)
                    .clickable { onPick(0) },
                contentAlignment = Alignment.Center,
            ) { Text("⦸", color = Color.White) }
        }
        items(Palette) { c ->
            val isSel = (selected and 0x00FFFFFF) == (c and 0x00FFFFFF) && selected != 0
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color(c))
                    .border(if (isSel) 3.dp else 1.dp, if (isSel) Accent else Color.Gray, CircleShape)
                    .clickable { onPick(c) }
            )
        }
    }
}

@Composable
fun Hint(text: String) {
    Text(text, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
}
