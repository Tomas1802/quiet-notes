package dev.quiet.notes

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** What stands on the shelf, next to the books. It needs [corner] dp at the end of the first shelf. */
enum class Figure(val corner: Int) { None(0), Lamp(118), Cat(162) }

/**
 * A wall with a shelf: its boards with their [edge] and [under]side, and the covers and the font of its books. [page] is the
 * blank page below it, if it isn't the color of other paper.
 */
class Scene(
    val figure: Figure, val cool: Boolean, val font: Int, val wall: Color, val ink: Color, val soft: Color,
    val board: Color, val edge: Color, val under: Color, val page: Page? = null,
) {
    class Page(val paper: Color, val ink: Color, val caret: Color)
}

/** [paper] is an uncolored note, [soft] is secondary text, [accent] marks what you can tap. */
class NoteTheme(
    val name: String,
    val dark: Boolean,
    val background: Color,
    val paper: Color,
    val ink: Color,
    val soft: Color,
    val accent: Color,
    scene: Scene? = null,
) {
    /** Any theme without a scene of its own gets a shelf in its colors. */
    val scene = scene ?: Scene(
        Figure.None, false, DEFAULT_FONT, background, ink, soft, lerp(background, ink, 0.22f), lerp(background, ink, 0.36f), lerp(background, ink, 0.52f),
    )
    /** Both walls of their own are dark. */
    val darkWall = dark || scene != null
    val page = this.scene.page ?: Scene.Page(paper, soft, accent)
    val scheme: ColorScheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = accent, onPrimary = if (dark) background else paper,
        background = background, onBackground = ink,
        surface = paper, onSurface = ink, onSurfaceVariant = soft, surfaceContainerLow = paper,
        error = error(dark),
    )
    /** For what is written on the wall. */
    val wallScheme = scheme.copy(background = this.scene.wall, onBackground = this.scene.ink, onSurfaceVariant = this.scene.soft, error = error(darkWall))

    private fun error(dark: Boolean) = if (dark) Color(0xFFF5AFA0) else Color(0xFF9C3527)
}

private fun light(name: String, background: Long, paper: Long, ink: Long, soft: Long, accent: Long, scene: Scene? = null) =
    NoteTheme(name, false, Color(background), Color(paper), Color(ink), Color(soft), Color(accent), scene)

private fun dark(name: String, background: Long, paper: Long, ink: Long, soft: Long, accent: Long, scene: Scene? = null) =
    NoteTheme(name, true, Color(background), Color(paper), Color(ink), Color(soft), Color(accent), scene)

private fun lamplight(wall: Long, soft: Long, board: Long, edge: Long, under: Long) =
    Scene(Figure.Lamp, false, 1, Color(wall), Color(0xFFF8E6CB), Color(soft), Color(board), Color(edge), Color(under))

private val Moonlit = Scene(
    Figure.Cat, true, 2, Color(0xFF2D3A5C), Color(0xFFE9EEFF), Color(0xFFB5C0E2), Color(0xFF1F2947), Color(0xFF5E70A4), Color(0xFF141B33),
    Scene.Page(Color(0xFFDDE4F7), Color(0xFF3E4A70), Color(0xFF54497F)),
)

// look.js in the Windows app has the same themes.
val NoteThemes = listOf(
    light(
        "Lamplight", 0xFFEBD3AC, 0xFFF7E5C6, 0xFF3A2328, 0xFF6A4740, 0xFF8A3B30,
        lamplight(0xFF3D2A34, 0xFFD9BFA6, 0xFF7A5140, 0xFFA87655, 0xFF4B3029),
    ),
    dark("Moonlight", 0xFF25304F, 0xFF33406A, 0xFFE9EEFF, 0xFFB5C0E2, 0xFFB9C8FF, Moonlit),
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
/** Lamplight once someone turned the lamp off. */
val LampOff = dark(
    "Lamplight", 0xFF1D2138, 0xFF2C2E49, 0xFFEFE3D2, 0xFFBDB6C4, 0xFFE9C79A,
    lamplight(0xFF1D2138, 0xFFBDB6C4, 0xFF553F44, 0xFF7C5F5C, 0xFF332A38),
)
val DefaultLight = NoteThemes.first()
val DefaultDark = NoteThemes.first { it.dark }
