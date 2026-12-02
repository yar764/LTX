package com.cutstudio.editor.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0E0E10)
val Panel = Color(0xFF16161A)
val Card = Color(0xFF222228)
val Accent = Color(0xFFFF2D55)
val Teal = Color(0xFF2EE6D6)
val TextColor = Color(0xFFB8860B)
val StickerColor = Color(0xFF8E44AD)
val MusicColor = Color(0xFF1E8C5A)
val VoiceColor = Color(0xFF2F6FDB)

@Composable
fun CutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            secondary = Teal,
            background = Bg,
            surface = Panel,
            surfaceVariant = Card,
        ),
        content = content,
    )
}
