package dev.serika.toka.ui

import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.serika.toka.data.Org
import dev.serika.toka.data.absolute

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

private val SEAL by lazy(LazyThreadSafetyMode.NONE) {
    path("M12 1.8l2.5 1.9 3.1-.3 1.1 2.9 2.7 1.6-.6 3 1.3 2.9-2.2 2.2-.2 3.1-3.1.6-1.9 2.5-2.7-1-2.7 1-1.9-2.5-3.1-.6-.2-3.1-2.2-2.2 1.3-2.9-.6-3 2.7-1.6 1.1-2.9 3.1.3L12 1.8Z")
}
private val INK = Color(0xFF0A0A0F)

/** What the badge stands for. Fills and lines on a 24 unit square, as in the website's VerifiedBadge.tsx. */
private class Kind(val label: String, val color: Color, fill: String? = null, line: String? = null, val width: Float = 2.3f, val lineColor: Color = INK) {
    val fill by lazy(LazyThreadSafetyMode.NONE) { fill?.let(::path) }
    val line by lazy(LazyThreadSafetyMode.NONE) { line?.let(::path) }
}

private val PERSON = Kind("Verified", Color(0xFFA78BFA), line = "m7.9 12.3 2.8 2.8 5.5-5.7")
private val KINDS = mapOf(
    "brand" to Kind("Verified brand", Color(0xFFF5B83D), "M7.4 9.9h9.2l.8 7H6.6l.8-7Z", "M9.7 11V8.9a2.3 2.3 0 0 1 4.6 0V11", 1.5f),
    "politics" to Kind("Verified political figure", Color(0xFF94A9C9), "M12 6 17.6 9.4v1H6.4v-1L12 6ZM7.4 11.2h1.9v3.6H7.4zM11.05 11.2h1.9v3.6h-1.9zM14.7 11.2h1.9v3.6h-1.9zM6.4 15.5h11.2v1.8H6.4z"),
    "news" to Kind("Verified news outlet", Color(0xFF38BDF8), "M8.2 7h7.6a1.3 1.3 0 0 1 1.3 1.3v7.6a1.3 1.3 0 0 1-1.3 1.3H8.2a1.3 1.3 0 0 1-1.3-1.3V8.3A1.3 1.3 0 0 1 8.2 7Z", "M8.9 9.7h6.2M8.9 12.2h6.2M8.9 14.6h3.6", 1.35f, Color(0xFF38BDF8)),
)

@Composable
fun VerifiedBadge(kind: String?, modifier: Modifier = Modifier, size: Dp = 17.dp) {
    val k = KINDS[kind] ?: PERSON
    Canvas(modifier.size(size).semantics { contentDescription = k.label }) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            drawPath(SEAL, k.color)
            k.fill?.let { drawPath(it, INK) }
            k.line?.let { drawPath(it, k.lineColor, style = Stroke(k.width, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
    }
}

/** The logo of the organisation someone is part of. Square, so it isn't taken for a person. With [onClick] it opens it. */
@Composable
fun OrgBadge(org: Org?, modifier: Modifier = Modifier, size: Dp = 17.dp, onClick: (() -> Unit)? = null) {
    if (org == null) return
    val shape = RoundedCornerShape(size * 0.27f)
    val src = absolute(org.avatar)
    var failed by remember(src) { mutableStateOf(false) }
    Box(
        modifier.size(size).clip(shape).background(Color(0xFF1B1B28)).border(1.dp, Color.White.copy(alpha = 0.16f), shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = "Part of ${org.name}" },
        Alignment.Center,
    ) {
        if (src == null || failed) Text(org.name.trim().take(1).uppercase(), style = T.small.copy(fontSize = (size.value * 0.55f).sp, lineHeight = size.value.sp, fontWeight = T.name.fontWeight), color = C.muted)
        else RemoteImage(src, null, Modifier.fillMaxSize(), onError = { failed = true })
    }
}

/** Behind the name of someone whose posts are only for their followers. */
@Composable
fun PrivateMark(modifier: Modifier = Modifier, size: Dp = 14.dp) = Icon(Icons.Lock, "Private profile", modifier.size(size), tint = C.muted)

/** Next to a name whose posts are written by AI. */
@Composable
fun AiChip(modifier: Modifier = Modifier) = Chip("AI", "Written by AI", modifier)

/** Posts by a program: a SerikaCord bot. */
@Composable
fun BotChip(modifier: Modifier = Modifier) = Chip("Bot", "A bot", modifier)

@Composable
private fun Chip(text: String, meaning: String, modifier: Modifier) = Text(
    text, modifier.clip(RoundedCornerShape(6.dp)).background(C.accentSoft).padding(horizontal = 5.dp).semantics { contentDescription = meaning },
    style = T.small.copy(fontSize = 11.sp, lineHeight = 17.sp, fontWeight = T.name.fontWeight), color = C.accentBright,
)
