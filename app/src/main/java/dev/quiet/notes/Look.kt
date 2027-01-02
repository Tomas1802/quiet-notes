package dev.quiet.notes

import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** [scale] evens out how large each face looks at the same size. */
class NoteFont(val name: String, val family: FontFamily, private val scale: Float = 1f) {
    fun style(size: Float, color: Color) = TextStyle(
        color = color,
        fontFamily = family,
        fontSize = (size * scale).sp,
        lineHeight = 1.5.em,
        // Minimum lets headings grow past the body's line height instead of being squeezed into it.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.Minimum),
    )
}

@OptIn(ExperimentalTextApi::class)
private fun variable(file: Int) = FontFamily(
    listOf(400, 500, 700).map {
        Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    }
)

// Notes store the position in these two lists: append, never reorder.
val NoteFonts = listOf(
    NoteFont("Figtree", variable(R.font.figtree)),
    NoteFont("Lora", variable(R.font.lora)),
    NoteFont("Josefin", variable(R.font.josefin_sans), 1.08f),
    NoteFont("Caveat", variable(R.font.caveat), 1.3f),
    NoteFont("Patrick Hand", FontFamily(Font(R.font.patrick_hand)), 1.12f),
    NoteFont("JetBrains Mono", variable(R.font.jetbrains_mono), 0.9f),
    NoteFont("Google Sans", variable(R.font.google_sans)),
    NoteFont(
        "Poppins",
        FontFamily(
            Font(R.font.poppins_regular, FontWeight.Normal),
            Font(R.font.poppins_medium, FontWeight.Medium),
            Font(R.font.poppins_bold, FontWeight.Bold),
        ),
        0.95f,
    ),
    NoteFont("Nunito", variable(R.font.nunito)),
    NoteFont("Space Grotesk", variable(R.font.space_grotesk)),
    NoteFont("Playfair", variable(R.font.playfair)),
    NoteFont("Comfortaa", variable(R.font.comfortaa), 0.95f),
    NoteFont("Courier Prime", FontFamily(Font(R.font.courier_prime, FontWeight.Normal), Font(R.font.courier_prime_bold, FontWeight.Bold))),
    NoteFont("Shantell Sans", variable(R.font.shantell_sans)),
)

/** Where a new note starts: Shantell Sans. */
const val DEFAULT_FONT = 13

/** The order the picker shows them in: clean, serif, handwritten, typewriter. */
val FontOrder = listOf(0, 6, 7, 8, 9, 2, 11, 1, 10, 3, 4, 13, 5, 12)

private val LocalTheme = staticCompositionLocalOf { DefaultLight }

val currentTheme @Composable get() = LocalTheme.current
val darkTheme @Composable get() = LocalTheme.current.dark

/** Without its own colors, it takes the theme's paper. */
class NoteColor(val name: String, val light: Color? = null, val dark: Color? = null) {
    val now @Composable get() = LocalTheme.current.let { (if (it.dark) dark else light) ?: it.paper }
}

val NoteColors = listOf(
    NoteColor("Paper"),
    NoteColor("Rain", Color(0xFFC9DDE8), Color(0xFF22485A)),
    NoteColor("Moss", Color(0xFFCFE0C9), Color(0xFF2F4A35)),
    NoteColor("Butter", Color(0xFFF1E5B0), Color(0xFF51461F)),
    NoteColor("Apricot", Color(0xFFF5D6BE), Color(0xFF5A3A26)),
    NoteColor("Rose", Color(0xFFF0CFD6), Color(0xFF57303C)),
    NoteColor("Iris", Color(0xFFDAD3EE), Color(0xFF3E3660)),
)

/** A color for words, readable (4.5:1) on every paper of its kind. */
class Ink(val name: String, val light: Color, val dark: Color) {
    val now @Composable get() = if (darkTheme) dark else light
}

// Notes store the names, and look.js in the Windows app has the same list: never change them.
val Inks = listOf(
    Ink("red", Color(0xFFBC0E18), Color(0xFFFD9A8F)),
    Ink("orange", Color(0xFF94490D), Color(0xFFF99E65)),
    Ink("green", Color(0xFF056D21), Color(0xFF77C77E)),
    Ink("blue", Color(0xFF0059C2), Color(0xFF88B6FA)),
    Ink("purple", Color(0xFF8038BD), Color(0xFFCCA3FC)),
    Ink("pink", Color(0xFFAC256A), Color(0xFFFC96BF)),
)

val Note.look get() = NoteFonts.getOrElse(font) { NoteFonts[0] }
/** How the open note is written. */
fun Note.pageStyle(ink: Color) = look.style(18f, ink).copy(textAlign = if (justified) TextAlign.Justify else TextAlign.Unspecified)
val Note.paper @Composable get() = NoteColors.getOrElse(color) { NoteColors[0] }.now

/** Three soft corners and one tight one, where the writing starts. */
val NoteShape = RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 20.dp)

private val Type = Typography().run { copy(labelLarge = labelLarge.copy(fontFamily = NoteFonts[0].family, fontSize = 16.sp)) }

@Composable
fun Look(settings: Settings, content: @Composable () -> Unit) {
    val chosen = settings.theme ?: if (isSystemInDarkTheme()) DefaultDark else DefaultLight
    val theme = if (chosen.name == LampOff.name && !settings.lit) LampOff else chosen
    CompositionLocalProvider(LocalTheme provides theme) {
        MaterialTheme(colorScheme = theme.scheme, typography = Type, content = content)
    }
}

/** Clock and battery icons have to contrast with what's behind them, not with the phone's mode. */
@Composable
fun Bars(dark: Boolean, background: Color) {
    val activity = LocalActivity.current as? ComponentActivity
    LaunchedEffect(dark, background) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        activity?.enableEdgeToEdge(bars, bars)
        activity?.window?.setBackgroundDrawable(ColorDrawable(background.toArgb()))
    }
}
