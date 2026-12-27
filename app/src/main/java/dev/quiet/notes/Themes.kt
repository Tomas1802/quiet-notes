package dev.quiet.notes

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** [paper] is an uncolored note, [soft] is secondary text, [accent] marks what you can tap. */
class NoteTheme(
    val name: String,
    val dark: Boolean,
    val background: Color,
    val paper: Color,
    val ink: Color,
    val soft: Color,
    val accent: Color,
) {
    val scheme: ColorScheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = accent, onPrimary = if (dark) background else paper,
        background = background, onBackground = ink,
        surface = paper, onSurface = ink, onSurfaceVariant = soft, surfaceContainerLow = paper,
        error = if (dark) Color(0xFFF5AFA0) else Color(0xFF9C3527),
    )
}

private fun light(name: String, background: Long, paper: Long, ink: Long, soft: Long, accent: Long) =
    NoteTheme(name, false, Color(background), Color(paper), Color(ink), Color(soft), Color(accent))

private fun dark(name: String, background: Long, paper: Long, ink: Long, soft: Long, accent: Long) =
    NoteTheme(name, true, Color(background), Color(paper), Color(ink), Color(soft), Color(accent))

val NoteThemes = listOf(
    light("Fog", 0xFFE6ECEE, 0xFFFBFDFD, 0xFF1C2B32, 0xFF52646C, 0xFF2C5F70),
    light("Snow", 0xFFFFFFFF, 0xFFF0F2F5, 0xFF181A1F, 0xFF5A6069, 0xFF3150C9),
    light("Lemon", 0xFFF9EC9F, 0xFFFFFDF0, 0xFF25233A, 0xFF615C3C, 0xFF3A43B0),
    light("Mint", 0xFFCFEBDD, 0xFFF8FFFB, 0xFF12302A, 0xFF446258, 0xFF0B6B56),
    light("Sky", 0xFFCDE3F6, 0xFFF9FCFF, 0xFF16283A, 0xFF456078, 0xFFA5371D),
    light("Blossom", 0xFFF8DDE2, 0xFFFFF9FA, 0xFF3B1C28, 0xFF77505D, 0xFFA5315A),
    light("Oat", 0xFFE9E3D3, 0xFFFEFCF5, 0xFF2B2A20, 0xFF625D4B, 0xFF586424),
    dark("Night", 0xFF172126, 0xFF223038, 0xFFE1EAED, 0xFFA3B4BB, 0xFF9CCBDA),
    dark("Black", 0xFF000000, 0xFF17191C, 0xFFECEEF1, 0xFF9DA3AA, 0xFFF2C75C),
    dark("Plum", 0xFF23182C, 0xFF35273F, 0xFFF1E7F5, 0xFFBAA8C5, 0xFFF0A3CF),
    dark("Forest", 0xFF12211A, 0xFF1F332A, 0xFFE3EEE6, 0xFF9FB6A8, 0xFFA5D88F),
)
val DefaultLight = NoteThemes.first()
val DefaultDark = NoteThemes.first { it.dark }
