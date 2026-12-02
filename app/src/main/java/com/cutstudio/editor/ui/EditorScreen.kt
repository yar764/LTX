package com.cutstudio.editor.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cutstudio.editor.media.ExportState
import com.cutstudio.editor.media.Exporter
import com.cutstudio.editor.media.MediaTools
import com.cutstudio.editor.media.PreviewController
import com.cutstudio.editor.model.OverlayKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Tool(val label: String, val icon: ImageVector, val enabled: Boolean = true, val action: () -> Unit)

@Composable
fun EditorScreen(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val project by vm.project.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val canUndo by vm.canUndo.collectAsStateWithLifecycle()
    val canRedo by vm.canRedo.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    val preview = remember { PreviewController(context.applicationContext) }
    val exporter = remember { Exporter(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { preview.release(); exporter.cancel() } }
    LaunchedEffect(project) { preview.update(project) }

    var timeMs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            timeMs = preview.currentTimeMs()
            playing = preview.player.isPlaying
            currentTimeHolder.longValue = timeMs
            delay(33)
        }
    }

    var panel by remember { mutableStateOf<PanelType?>(null) }
    var exportState by remember { mutableStateOf<ExportState>(ExportState.Idle) }
    var showExportDialog by remember { mutableStateOf(false) }

    // Close a panel that no longer matches the selection.
    LaunchedEffect(selection) {
        val p = panel ?: return@LaunchedEffect
        val needsClip = p in setOf(PanelType.SPEED, PanelType.VOLUME, PanelType.TRIM, PanelType.IMAGE_DUR, PanelType.FADE)
        val needsOverlay = p in setOf(PanelType.TEXT_EDIT, PanelType.TEXT_STYLE, PanelType.TIMING)
        if ((needsClip && selection !is Selection.ClipSel) ||
            (needsOverlay && selection !is Selection.OverlaySel) ||
            (p == PanelType.AUDIO_VOL && selection !is Selection.AudioSel)
        ) panel = null
    }

    val pickClips = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        val sel = selection
        val at = if (sel is Selection.ClipSel) project.clips.indexOfFirst { it.id == sel.id } + 1 else null
        vm.addClips(uris, at)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            vm.addAudio(uri)
        }
    }
    val pickSticker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { vm.addImageOverlay(timeMs, uri); panel = null }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) panel = PanelType.RECORD
        else Toast.makeText(context, "برای ضبط صدا اجازه‌ی میکروفون لازم است", Toast.LENGTH_SHORT).show()
    }

    fun addMedia() = pickClips.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))

    fun startExport() {
        preview.pause()
        val p = project
        scope.launch {
            exportState = ExportState.Running(0)
            val bitmaps = withContext(Dispatchers.IO) {
                p.overlays.filter { it.kind == OverlayKind.IMAGE && it.imageUri != null }.mapNotNull { o ->
                    runCatching { MediaTools.loadBitmap(context, o.imageUri!!, 1600) }.getOrNull()?.let { o.id to it }
                }.toMap<String, Bitmap>()
            }
            exporter.start(p, bitmaps) { exportState = it }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding()
    ) {
        // ---------- Top bar ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("کات استودیو", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
            IconButton(onClick = vm::undo, enabled = canUndo) {
                Icon(Icons.Filled.Undo, "بازگشت", tint = if (canUndo) Color.White else Color.DarkGray)
            }
            IconButton(onClick = vm::redo, enabled = canRedo) {
                Icon(Icons.Filled.Redo, "انجام دوباره", tint = if (canRedo) Color.White else Color.DarkGray)
            }
            Button(
                onClick = { showExportDialog = true },
                enabled = project.clips.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent),
                shape = RoundedCornerShape(10.dp),
            ) { Text("خروجی") }
        }

        // ---------- Preview ----------
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                PreviewArea(project, preview, timeMs, selection, vm, ::addMedia, Modifier.fillMaxSize())
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Accent)
            }
        }

        // ---------- Transport ----------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${fmtTime(timeMs)} / ${fmtTime(project.durationMs)}", color = Color.LightGray, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            IconButton(onClick = { preview.togglePlay() }, enabled = project.clips.isNotEmpty()) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "پخش", tint = Color.White,
                    modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.weight(1f))
        }

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Timeline(project, preview, timeMs, playing, selection, vm, ::addMedia, Modifier.height(190.dp))
        }

        // ---------- Tools ----------
        val current = panel
        if (current != null) {
            PanelHost(
                type = current, project = project, selection = selection, vm = vm,
                onClose = { panel = null },
                onPickStickerImage = { pickSticker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onVoiceRecorded = { uri -> vm.addAudio(uri, voiceover = true); panel = null },
            )
        } else {
            val tools = toolsFor(
                selection = selection, project = project, timeMs = timeMs, vm = vm,
                openPanel = { panel = it },
                addMedia = ::addMedia,
                addAudio = { pickAudio.launch(arrayOf("audio/*")) },
                record = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) panel = PanelType.RECORD
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
            )
            Toolbar(tools, onBack = if (selection != Selection.None) ({ vm.select(Selection.None) }) else null)
        }
    }

    // ---------- Export dialogs ----------
    if (showExportDialog) {
        val (w, h) = project.outputSize()
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("خروجی ویدیو") },
            text = {
                Column {
                    Text("کیفیت: ${w}×${h} • مدت: ${fmtTime(project.durationMs)}")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(720 to "720p", 1080 to "1080p", 1440 to "2K").forEach { (r, l) ->
                            val sel = project.resolution == r
                            Box(
                                Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) Accent else Card)
                                    .clickable { vm.edit { it.copy(resolution = r) } }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) { Text(l, color = Color.White) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false; startExport() }) { Text("شروع خروجی") }
            },
            dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("انصراف") } },
        )
    }

    when (val s = exportState) {
        is ExportState.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text("در حال ساخت ویدیو…") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text("${s.progress}%")
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { exporter.cancel(); exportState = ExportState.Idle }) { Text("لغو") }
            },
        )
        is ExportState.Done -> AlertDialog(
            onDismissRequest = { exportState = ExportState.Idle },
            title = { Text("ویدیو آماده است ✅") },
            text = { Text(if (s.savedTo.isNotEmpty()) "ذخیره شد در: ${s.savedTo}" else "ویدیو ساخته شد.") },
            confirmButton = {
                TextButton(onClick = {
                    val uri = exporter.shareUri(s.file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "اشتراک‌گذاری"))
                }) { Text("اشتراک‌گذاری") }
            },
            dismissButton = { TextButton(onClick = { exportState = ExportState.Idle }) { Text("بستن") } },
        )
        is ExportState.Failed -> AlertDialog(
            onDismissRequest = { exportState = ExportState.Idle },
            title = { Text("خطا در ساخت خروجی") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { exportState = ExportState.Idle }) { Text("باشه") } },
        )
        ExportState.Idle -> {}
    }
}

private fun toolsFor(
    selection: Selection,
    project: com.cutstudio.editor.model.Project,
    timeMs: Long,
    vm: EditorViewModel,
    openPanel: (PanelType) -> Unit,
    addMedia: () -> Unit,
    addAudio: () -> Unit,
    record: () -> Unit,
): List<Tool> = when (selection) {
    Selection.None -> listOf(
        Tool("افزودن", Icons.Filled.AddPhotoAlternate) { addMedia() },
        Tool("تقسیم", Icons.Filled.ContentCut, project.clips.isNotEmpty()) { vm.splitAt(timeMs) },
        Tool("موسیقی", Icons.Filled.MusicNote) { addAudio() },
        Tool("ضبط صدا", Icons.Filled.Mic) { record() },
        Tool("متن", Icons.Filled.TextFields, project.clips.isNotEmpty()) { vm.addText(timeMs); openPanel(PanelType.TEXT_EDIT) },
        Tool("استیکر", Icons.Filled.EmojiEmotions, project.clips.isNotEmpty()) { openPanel(PanelType.STICKERS) },
        Tool("فیلتر", Icons.Filled.FilterVintage) { openPanel(PanelType.FILTER) },
        Tool("تنظیم رنگ", Icons.Filled.Tune) { openPanel(PanelType.ADJUST) },
        Tool("بوم", Icons.Filled.AspectRatio) { openPanel(PanelType.CANVAS) },
    )
    is Selection.ClipSel -> {
        val c = project.clips.firstOrNull { it.id == selection.id }
        val id = selection.id
        buildList {
            add(Tool("تقسیم", Icons.Filled.ContentCut) { vm.splitAt(timeMs) })
            if (c?.isImage == true) add(Tool("مدت", Icons.Filled.Timer) { openPanel(PanelType.IMAGE_DUR) })
            else {
                add(Tool("برش", Icons.Filled.Crop) { openPanel(PanelType.TRIM) })
                add(Tool("سرعت", Icons.Filled.Speed) { openPanel(PanelType.SPEED) })
                add(Tool("صدا", Icons.Filled.VolumeUp) { openPanel(PanelType.VOLUME) })
            }
            add(Tool("چرخش", Icons.Filled.RotateRight) { vm.updateClip(id) { it.copy(rotation = (it.rotation + 90) % 360) } })
            add(Tool("آینه", Icons.Filled.Flip) { vm.updateClip(id) { it.copy(flipH = !it.flipH) } })
            add(Tool("آینه عمودی", Icons.Filled.SwapVert) { vm.updateClip(id) { it.copy(flipV = !it.flipV) } })
            add(Tool("محو", Icons.Filled.Gradient) { openPanel(PanelType.FADE) })
            add(Tool("تکثیر", Icons.Filled.ContentCopy) { vm.duplicateClip(id) })
            add(Tool("به چپ", Icons.Filled.ArrowBack) { vm.moveClip(id, -1) })
            add(Tool("به راست", Icons.Filled.ArrowForward) { vm.moveClip(id, 1) })
            add(Tool("حذف", Icons.Filled.Delete) { vm.deleteClip(id) })
        }
    }
    is Selection.OverlaySel -> {
        val o = project.overlays.firstOrNull { it.id == selection.id }
        val id = selection.id
        buildList {
            if (o?.kind == OverlayKind.TEXT) {
                add(Tool("ویرایش", Icons.Filled.Edit) { openPanel(PanelType.TEXT_EDIT) })
                add(Tool("سبک", Icons.Filled.Palette) { openPanel(PanelType.TEXT_STYLE) })
            } else {
                add(Tool("اندازه", Icons.Filled.PhotoSizeSelectLarge) { openPanel(PanelType.TEXT_STYLE) })
            }
            add(Tool("زمان", Icons.Filled.Schedule) { openPanel(PanelType.TIMING) })
            add(Tool("وسط", Icons.Filled.CenterFocusStrong) { vm.updateOverlay(id) { it.copy(x = 0f, y = 0f, rotation = 0f) } })
            add(Tool("تکثیر", Icons.Filled.ContentCopy) { vm.duplicateOverlay(id) })
            add(Tool("حذف", Icons.Filled.Delete) { vm.deleteOverlay(id) })
        }
    }
    is Selection.AudioSel -> listOf(
        Tool("بلندی صدا", Icons.Filled.VolumeUp) { openPanel(PanelType.AUDIO_VOL) },
        Tool("حذف", Icons.Filled.Delete) { vm.deleteAudio(selection.id) },
    )
}

@Composable
private fun Toolbar(tools: List<Tool>, onBack: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, "بستن", tint = Color.White) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            items(tools) { t ->
                Column(
                    Modifier
                        .width(64.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = t.enabled, onClick = t.action)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, t.label, tint = if (t.enabled) Color.White else Color.DarkGray, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(t.label, color = if (t.enabled) Color.LightGray else Color.DarkGray, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }
}
