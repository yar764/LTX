package com.cutstudio.editor.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cutstudio.editor.media.MediaTools
import com.cutstudio.editor.model.AudioTrack
import com.cutstudio.editor.model.Clip
import com.cutstudio.editor.model.Overlay
import com.cutstudio.editor.model.OverlayKind
import com.cutstudio.editor.model.Project
import com.cutstudio.editor.model.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Selection {
    data object None : Selection
    data class ClipSel(val id: String) : Selection
    data class OverlaySel(val id: String) : Selection
    data class AudioSel(val id: String) : Selection
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val _project = MutableStateFlow(Project())
    val project: StateFlow<Project> = _project.asStateFlow()

    private val _selection = MutableStateFlow<Selection>(Selection.None)
    val selection: StateFlow<Selection> = _selection.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val undoStack = ArrayDeque<Project>()
    private val redoStack = ArrayDeque<Project>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo

    /** Live edits (slider drags) skip history; [commit] records one undo step. */
    private var pendingBase: Project? = null

    private fun push(new: Project) {
        commit()
        undoStack.addLast(_project.value)
        if (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
        _project.value = new
        refreshFlags()
    }

    private fun refreshFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    fun edit(transform: (Project) -> Project) = push(transform(_project.value))

    /** Updates without creating an undo step until [commit] is called. */
    fun live(transform: (Project) -> Project) {
        if (pendingBase == null) pendingBase = _project.value
        _project.value = transform(_project.value)
    }

    fun commit() {
        val base = pendingBase ?: return
        pendingBase = null
        if (base == _project.value) return
        undoStack.addLast(base)
        redoStack.clear()
        refreshFlags()
    }

    fun undo() {
        commit()
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_project.value)
        _project.value = prev
        validateSelection(); refreshFlags()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_project.value)
        _project.value = next
        validateSelection(); refreshFlags()
    }

    fun select(s: Selection) { commit(); _selection.value = s }

    private fun validateSelection() {
        val p = _project.value
        val ok = when (val s = _selection.value) {
            Selection.None -> true
            is Selection.ClipSel -> p.clips.any { it.id == s.id }
            is Selection.OverlaySel -> p.overlays.any { it.id == s.id }
            is Selection.AudioSel -> p.audios.any { it.id == s.id }
        }
        if (!ok) _selection.value = Selection.None
    }

    // ---------- Adding media ----------

    fun addClips(uris: List<Uri>, atIndex: Int? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            val clips = uris.mapNotNull { MediaTools.probeClip(getApplication(), it) }
            _busy.value = false
            if (clips.isEmpty()) return@launch
            edit { p ->
                val list = p.clips.toMutableList()
                val idx = (atIndex ?: list.size).coerceIn(0, list.size)
                list.addAll(idx, clips)
                p.copy(clips = list)
            }
        }
    }

    fun addAudio(uri: Uri, voiceover: Boolean = false) {
        viewModelScope.launch {
            val t = MediaTools.probeAudio(getApplication(), uri, voiceover) ?: return@launch
            edit { it.copy(audios = it.audios + t) }
            _selection.value = Selection.AudioSel(t.id)
        }
    }

    fun addText(atMs: Long, text: String = "متن خود را بنویسید") {
        val o = Overlay(kind = OverlayKind.TEXT, text = text, startMs = atMs, endMs = atMs + 3000)
        edit { it.copy(overlays = it.overlays + clampOverlay(o, it)) }
        _selection.value = Selection.OverlaySel(o.id)
    }

    fun addSticker(atMs: Long, emoji: String) {
        val o = Overlay(kind = OverlayKind.TEXT, text = emoji, size = 0.12f, bold = false,
            startMs = atMs, endMs = atMs + 3000)
        edit { it.copy(overlays = it.overlays + clampOverlay(o, it)) }
        _selection.value = Selection.OverlaySel(o.id)
    }

    fun addImageOverlay(atMs: Long, uri: Uri) {
        val o = Overlay(kind = OverlayKind.IMAGE, imageUri = uri, size = 0.25f,
            startMs = atMs, endMs = atMs + 3000)
        edit { it.copy(overlays = it.overlays + clampOverlay(o, it)) }
        _selection.value = Selection.OverlaySel(o.id)
    }

    private fun clampOverlay(o: Overlay, p: Project): Overlay {
        val d = p.durationMs.coerceAtLeast(1000)
        val s = o.startMs.coerceIn(0, (d - 500).coerceAtLeast(0))
        return o.copy(startMs = s, endMs = o.endMs.coerceIn(s + 200, d.coerceAtLeast(s + 200)))
    }

    // ---------- Clip operations ----------

    fun updateClip(id: String, liveEdit: Boolean = false, f: (Clip) -> Clip) {
        val t: (Project) -> Project = { p -> p.copy(clips = p.clips.map { if (it.id == id) f(it) else it }) }
        if (liveEdit) live(t) else edit(t)
    }

    fun splitAt(timeMs: Long) {
        val p = _project.value
        val (i, local) = p.locate(timeMs)
        val clip = p.clips.getOrNull(i) ?: return
        if (local < 100 || clip.outDurationMs - local < 100) return
        val (a, b) = if (clip.isImage) {
            clip.copy(imageDurationMs = local) to
                clip.copy(id = newId(), imageDurationMs = clip.imageDurationMs - local, fadeIn = false)
        } else {
            val cut = clip.trimStartMs + (local * clip.speed).toLong()
            clip.copy(trimEndMs = cut, fadeOut = false) to
                clip.copy(id = newId(), trimStartMs = cut, fadeIn = false)
        }
        val a2 = if (clip.isImage) a.copy(fadeOut = false) else a
        edit { it.copy(clips = it.clips.toMutableList().apply { set(i, a2); add(i + 1, b) }) }
        _selection.value = Selection.ClipSel(b.id)
    }

    fun deleteClip(id: String) {
        edit { it.copy(clips = it.clips.filterNot { c -> c.id == id }) }
        _selection.value = Selection.None
    }

    fun duplicateClip(id: String) {
        edit { p ->
            val i = p.clips.indexOfFirst { it.id == id }
            if (i < 0) p else p.copy(clips = p.clips.toMutableList().apply { add(i + 1, p.clips[i].copy(id = newId())) })
        }
    }

    fun moveClip(id: String, delta: Int) {
        edit { p ->
            val i = p.clips.indexOfFirst { it.id == id }
            val j = i + delta
            if (i < 0 || j !in p.clips.indices) p
            else p.copy(clips = p.clips.toMutableList().apply { add(j, removeAt(i)) })
        }
    }

    // ---------- Overlay / audio operations ----------

    fun updateOverlay(id: String, liveEdit: Boolean = false, f: (Overlay) -> Overlay) {
        val t: (Project) -> Project = { p -> p.copy(overlays = p.overlays.map { if (it.id == id) f(it) else it }) }
        if (liveEdit) live(t) else edit(t)
    }

    fun deleteOverlay(id: String) {
        edit { it.copy(overlays = it.overlays.filterNot { o -> o.id == id }) }
        _selection.value = Selection.None
    }

    fun duplicateOverlay(id: String) {
        val src = _project.value.overlays.firstOrNull { it.id == id } ?: return
        val copy = src.copy(id = newId(), x = (src.x + 0.1f).coerceAtMost(1f), y = (src.y + 0.1f).coerceAtMost(1f))
        edit { it.copy(overlays = it.overlays + copy) }
        _selection.value = Selection.OverlaySel(copy.id)
    }

    fun updateAudio(id: String, liveEdit: Boolean = false, f: (AudioTrack) -> AudioTrack) {
        val t: (Project) -> Project = { p -> p.copy(audios = p.audios.map { if (it.id == id) f(it) else it }) }
        if (liveEdit) live(t) else edit(t)
    }

    fun deleteAudio(id: String) {
        edit { it.copy(audios = it.audios.filterNot { a -> a.id == id }) }
        _selection.value = Selection.None
    }
}
