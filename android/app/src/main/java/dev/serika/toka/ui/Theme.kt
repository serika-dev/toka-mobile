@file:OptIn(ExperimentalTextApi::class)

package dev.serika.toka.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.serika.toka.R
import dev.serika.toka.data.Store

/** Toka's colours, as in the website's globals.css. */
object C {
    val bg = Color(0xFF0A0A0F)
    val panel = Color(0xFF101018)
    val raised = Color(0xFF16161F)
    val field = Color(0xFF191923)
    val line = Color(0x14FFFFFF)
    val lineStrong = Color(0x24FFFFFF)
    val text = Color(0xFFEDEDF2)
    val muted = Color(0xFF8F8FA0)
    val faint = Color(0xFF656575)
    val accent = Color(0xFF8B5CF6)
    val accentBright = Color(0xFFA78BFA)
    val accentSoft = Color(0x268B5CF6)
    val like = Color(0xFFF43F73)
    val repost = Color(0xFF34D399)
    val danger = Color(0xFFF87171)
}

private fun variable(id: Int, vararg weights: Int) =
    FontFamily(weights.map { Font(id, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

private val inter = variable(R.font.inter, 400, 500, 600)
private val display = variable(R.font.space_grotesk, 600, 700)

object T {
    val title = TextStyle(fontFamily = display, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.4).sp, color = C.text)
    val big = title.copy(fontSize = 30.sp, lineHeight = 35.sp, letterSpacing = (-0.9).sp)
    val heading = title.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight(600), letterSpacing = (-0.2).sp)
    val body = TextStyle(fontFamily = inter, fontSize = 15.sp, lineHeight = 22.sp, color = C.text)
    val large = body.copy(fontSize = 18.sp, lineHeight = 27.sp)
    val name = body.copy(fontWeight = FontWeight(600), lineHeight = 20.sp)
    val small = body.copy(fontSize = 13.sp, lineHeight = 18.sp, color = C.muted)
    val button = body.copy(fontWeight = FontWeight(600), fontSize = 14.sp, lineHeight = 18.sp)
}

val LocalStore = staticCompositionLocalOf<Store> { error("No store") }
val LocalNav = staticCompositionLocalOf<Nav> { error("No nav") }

private val colors = darkColorScheme(
    primary = C.accent, onPrimary = Color.White, secondary = C.accentBright, background = C.bg, onBackground = C.text,
    surface = C.bg, onSurface = C.text, surfaceVariant = C.raised, onSurfaceVariant = C.muted, surfaceContainer = C.raised,
    surfaceContainerLow = C.panel, surfaceContainerHigh = C.raised, surfaceContainerHighest = C.field, outline = C.lineStrong,
    outlineVariant = C.line, error = C.danger, inverseSurface = C.raised, inverseOnSurface = C.text, inversePrimary = C.accentBright, scrim = Color.Black,
)

@Composable
fun TokaTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, content = content)
