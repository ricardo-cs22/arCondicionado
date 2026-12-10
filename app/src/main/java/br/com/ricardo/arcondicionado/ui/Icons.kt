package br.com.ricardo.arcondicionado.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.ricardo.arcondicionado.AcMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Ícones desenhados em vetor (sem biblioteca de ícones), finos e simples. */
enum class Glyph { Snowflake, Droplet, Fan, Auto, Sun, Thermometer, Power, SwingV, SwingH, Leaf }

fun AcMode.glyph(): Glyph = when (this) {
    AcMode.COOL -> Glyph.Snowflake
    AcMode.DRY -> Glyph.Droplet
    AcMode.FAN -> Glyph.Fan
    AcMode.AUTO -> Glyph.Auto
    AcMode.HEAT -> Glyph.Sun
}

@Composable
fun AcIcon(glyph: Glyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        when (glyph) {
            Glyph.Snowflake -> snowflake(color)
            Glyph.Droplet -> droplet(color)
            Glyph.Fan -> fan(color)
            Glyph.Auto -> auto(color)
            Glyph.Sun -> sun(color)
            Glyph.Thermometer -> thermometer(color)
            Glyph.Power -> power(color)
            Glyph.SwingV -> swing(color)
            Glyph.SwingH -> rotate(90f) { swing(color) }
            Glyph.Leaf -> leaf(color)
        }
    }
}

/** Folha (modo eco): contorno em gota inclinada com nervura central. */
private fun DrawScope.leaf(color: Color) {
    val w = u(0.09f)
    val outline = Path().apply {
        moveTo(u(0.14f), u(0.86f))
        cubicTo(u(0.10f), u(0.40f), u(0.40f), u(0.12f), u(0.88f), u(0.12f))
        cubicTo(u(0.88f), u(0.60f), u(0.60f), u(0.90f), u(0.14f), u(0.86f))
        close()
    }
    drawPath(outline, color, style = Stroke(w, cap = StrokeCap.Round))
    drawLine(color, p(0.14f, 0.86f), p(0.62f, 0.38f), w, StrokeCap.Round)
}

/** Seta dupla (↕): oscilação. */
private fun DrawScope.swing(color: Color) {
    val w = u(0.09f)
    val top = u(0.08f)
    val bottom = u(0.92f)
    val cx = center.x
    drawLine(color, Offset(cx, top), Offset(cx, bottom), w, StrokeCap.Round)
    val a = u(0.2f)
    drawLine(color, Offset(cx, top), Offset(cx - a, top + a), w, StrokeCap.Round)
    drawLine(color, Offset(cx, top), Offset(cx + a, top + a), w, StrokeCap.Round)
    drawLine(color, Offset(cx, bottom), Offset(cx - a, bottom - a), w, StrokeCap.Round)
    drawLine(color, Offset(cx, bottom), Offset(cx + a, bottom - a), w, StrokeCap.Round)
}

private fun DrawScope.u(f: Float) = size.minDimension * f
private fun DrawScope.p(x: Float, y: Float) = Offset(u(x), u(y))

private fun DrawScope.snowflake(color: Color) {
    val c = center
    val r = u(0.46f)
    val w = u(0.09f)
    for (k in 0 until 6) {
        val a = (k * 60 - 90) * PI.toFloat() / 180f
        val dir = Offset(cos(a), sin(a))
        val perp = Offset(-dir.y, dir.x)
        drawLine(color, c, c + dir * r, w, StrokeCap.Round)
        val tip = c + dir * (r * 0.62f)
        drawLine(color, tip, c + dir * (r * 0.9f) + perp * (r * 0.24f), w, StrokeCap.Round)
        drawLine(color, tip, c + dir * (r * 0.9f) - perp * (r * 0.24f), w, StrokeCap.Round)
    }
}

private fun DrawScope.droplet(color: Color) {
    val r = u(0.27f)
    val cy = u(0.62f)
    val path = Path().apply {
        moveTo(u(0.5f), u(0.06f))
        lineTo(u(0.5f) + r * 0.866f, cy - r * 0.5f)
        lineTo(u(0.5f) - r * 0.866f, cy - r * 0.5f)
        close()
    }
    drawPath(path, color)
    drawCircle(color, r, Offset(u(0.5f), cy))
}

private fun DrawScope.fan(color: Color) {
    for (k in 0 until 3) {
        rotate(k * 120f) {
            drawOval(color, topLeft = p(0.40f, 0.04f), size = Size(u(0.26f), u(0.42f)))
        }
    }
    drawCircle(color, u(0.11f), center)
}

private fun DrawScope.auto(color: Color) {
    val w = u(0.1f)
    val inset = u(0.12f)
    drawArc(
        color, startAngle = -60f, sweepAngle = 290f, useCenter = false,
        topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset),
        style = Stroke(w, cap = StrokeCap.Round),
    )
    // ponta da seta no fim do arco (≈ 230° → saída em -70°)
    val arrow = Path().apply {
        moveTo(u(0.60f), u(0.02f))
        lineTo(u(0.86f), u(0.16f))
        lineTo(u(0.60f), u(0.32f))
        close()
    }
    drawPath(arrow, color)
    drawCircle(color, u(0.1f), center)
}

private fun DrawScope.sun(color: Color) {
    val c = center
    drawCircle(color, u(0.2f), c)
    val w = u(0.08f)
    for (k in 0 until 8) {
        val a = k * 45 * PI.toFloat() / 180f
        val dir = Offset(cos(a), sin(a))
        drawLine(color, c + dir * u(0.32f), c + dir * u(0.46f), w, StrokeCap.Round)
    }
}

private fun DrawScope.thermometer(color: Color) {
    val w = u(0.09f)
    drawRoundRect(
        color, topLeft = p(0.37f, 0.04f), size = Size(u(0.26f), u(0.6f)),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(u(0.13f)),
        style = Stroke(w),
    )
    drawCircle(color, u(0.2f), p(0.5f, 0.76f))
    drawLine(color, p(0.5f, 0.3f), p(0.5f, 0.7f), w, StrokeCap.Round)
}

private fun DrawScope.power(color: Color) {
    val s = size.minDimension
    val w = s * 0.12f
    drawArc(
        color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
        topLeft = Offset(w, w * 1.3f), size = Size(s - 2 * w, s - 2 * w),
        style = Stroke(w, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(s / 2, w * 0.6f), Offset(s / 2, s * 0.47f), w, StrokeCap.Round)
}
