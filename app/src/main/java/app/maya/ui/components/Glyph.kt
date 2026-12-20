package app.maya.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One stroke shape of a glyph, on a 24x24 grid. */
sealed interface GlyphPart {
    data class P(val d: String) : GlyphPart
    data class C(val cx: Float, val cy: Float, val r: Float) : GlyphPart
    data class R(val x: Float, val y: Float, val w: Float, val h: Float, val rx: Float) : GlyphPart
}

private fun p(d: String) = GlyphPart.P(d)
private fun c(cx: Number, cy: Number, r: Number) = GlyphPart.C(cx.toFloat(), cy.toFloat(), r.toFloat())
private fun r(x: Number, y: Number, w: Number, h: Number, rx: Number) =
    GlyphPart.R(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), rx.toFloat())

/**
 * The line icons of Maya's new screens, drawn from the mockup's 24x24 outlines (2px strokes, round ends). Arc flags
 * are written out with spaces so the path parser reads them the same everywhere.
 */
enum class Glyph(vararg val parts: GlyphPart) {
    HELP(c(12, 12, 9), p("M9.5 9.5a2.5 2.5 0 0 1 5 0c0 1.7-2.5 2-2.5 3.5M12 17h.01")),
    CAR(p("M5 17h14l-1.5-6.5a2 2 0 0 0 -2-1.5h-7a2 2 0 0 0 -2 1.5z"), c(8, 17, 2), c(16, 17, 2)),
    CHAT(p("M21 12a8 8 0 0 1 -11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z")),
    SEND(p("M22 2L11 13M22 2l-7 20-4-9-9-4z")),
    MIC(r(9, 3, 6, 12, 3), p("M5 11a7 7 0 0 0 14 0M12 18v3")),
    MIC_STAND(r(9, 3, 6, 11, 3), p("M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8")),
    DROP(p("M12 3s6 6.5 6 11a6 6 0 0 1 -12 0c0-4.5 6-11 6-11z")),
    HOME(p("M3 11l9-7 9 7v9a1 1 0 0 1 -1 1h-5v-6H9v6H4a1 1 0 0 1 -1-1z")),
    TASKS(p("M9 11l3 3 8-8"), p("M20 12v7a2 2 0 0 1 -2 2H6a2 2 0 0 1 -2-2V5a2 2 0 0 1 2-2h9")),
    SETTINGS(p("M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12"), c(16, 6, 2), c(10, 12, 2), c(18, 18, 2)),
    SPARKLE(
        p("M12 3l1.8 4.6L18 9.5l-4.2 1.9L12 16l-1.8-4.6L6 9.5l4.2-1.9z"),
        p("M19 15l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z"),
    ),
    CHEVRON(p("M9 6l6 6-6 6")),
    PLAY(c(12, 12, 9), p("M10 8.5l5 3.5-5 3.5z")),
    REPEAT(p("M21 12a9 9 0 1 1 -3-6.7L21 8"), p("M21 3v5h-5")),
    SEARCH(c(11, 11, 7), p("M21 21l-4.3-4.3")),
    GRID(r(3, 3, 7, 7, 2), r(14, 3, 7, 7, 2), r(3, 14, 7, 7, 2), r(14, 14, 7, 7, 2)),
    CHIP(r(6, 6, 12, 12, 2), p("M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4")),
    PROMPT(p("M4 17l6-5-6-5M12 19h8")),
    BACK(p("M15 18l-6-6 6-6")),
    CLOSE(p("M6 6l12 12M18 6L6 18")),
    NETWORK(c(5, 12, 2), c(19, 5, 2), c(19, 19, 2), p("M7 12h4l6-6M11 12l6 6")),
    CODE(p("M8 7l-5 5 5 5M16 7l5 5-5 5M14 4l-4 16")),
    PHONE(r(6, 2, 12, 20, 3), p("M11 18h2")),
    ARROW(p("M5 12h14M13 6l6 6-6 6")),
    BROWSER(r(3, 4, 18, 16, 3), p("M3 9h18M7 6.5h.01M10 6.5h.01")),
    CHECK(p("M5 12l5 5L20 7")),
    LOCK(r(4, 11, 16, 10, 2), p("M8 11V7a4 4 0 0 1 8 0v4")),
    HAND(
        p("M9 12V5a2 2 0 0 1 4 0v6"),
        p("M13 10a2 2 0 0 1 4 0v1.5"),
        p("M17 11a2 2 0 0 1 4 0V15a7 7 0 0 1 -7 7h-1a7 7 0 0 1 -5.6-2.8L4.6 15.5a2 2 0 0 1 3.2-2.4L9 14.5"),
    ),
    SHIELD(p("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"), p("M9 12l2 2 4-4")),
    BELL(p("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9"), p("M10.3 21a1.9 1.9 0 0 0 3.4 0")),
    CALENDAR(r(3, 5, 18, 16, 3), p("M3 10h18M8 3v4M16 3v4")),
    CLOCK(c(12, 13, 7), p("M12 10v3l2 2M5 4L2 7M19 4l3 3")),
    EYE(p("M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"), c(12, 12, 3)),
}

/** Draws a [Glyph] in [tint]. Decorative: the text next to it says what it means. */
@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    val paths = remember(glyph) {
        glyph.parts.filterIsInstance<GlyphPart.P>().map { PathParser().parsePathString(it.d).toPath() }
    }
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        val stroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(k, pivot = Offset.Zero) {
            var i = 0
            for (part in glyph.parts) {
                when (part) {
                    is GlyphPart.P -> drawPath(paths[i++], tint, style = stroke)
                    is GlyphPart.C -> drawCircle(tint, part.r, Offset(part.cx, part.cy), style = stroke)
                    is GlyphPart.R -> drawRoundRect(
                        tint, Offset(part.x, part.y), Size(part.w, part.h), CornerRadius(part.rx), style = stroke,
                    )
                }
            }
        }
    }
}

