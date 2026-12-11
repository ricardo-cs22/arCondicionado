package br.com.ricardo.arcondicionado.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Ícones de contorno do menu de Ajustes, desenhados à mão (sem biblioteca de ícones). */
enum class MenuIcon { Gear, Touch, Search, Account }

/** Cinza neutro dos botões do menu. */
private val MenuSurface = Color(0xFF232427)

@Composable
fun MenuIconView(icon: MenuIcon, tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = s * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (icon) {
            MenuIcon.Gear -> gear(tint, stroke, s)
            MenuIcon.Touch -> touch(tint, stroke, s)
            MenuIcon.Search -> search(tint, stroke, s)
            MenuIcon.Account -> account(tint, stroke, s)
        }
    }
}

private fun DrawScope.gear(tint: Color, stroke: Stroke, s: Float) {
    val c = center
    val outer = s * 0.46f
    val inner = s * 0.35f
    val teeth = 8
    val path = Path()
    val step = 2 * PI / teeth
    for (i in 0 until teeth) {
        val a = i * step - PI / 2
        // dente: sobe, topo, desce, vale
        val pts = listOf(
            a - step * 0.30 to inner, a - step * 0.18 to outer,
            a + step * 0.18 to outer, a + step * 0.30 to inner,
        )
        pts.forEachIndexed { j, (ang, r) ->
            val p = Offset(c.x + r * cos(ang).toFloat(), c.y + r * sin(ang).toFloat())
            if (i == 0 && j == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
    }
    path.close()
    drawPath(path, tint, style = stroke)
    drawCircle(tint, radius = s * 0.14f, center = c, style = stroke)
}

private fun DrawScope.touch(tint: Color, stroke: Stroke, s: Float) {
    // dedo apontando para um toque, com onda em volta da ponta
    val tip = Offset(s * 0.42f, s * 0.30f)
    drawArc(tint, 200f, 140f, false, Offset(tip.x - s * 0.22f, tip.y - s * 0.22f), Size(s * 0.44f, s * 0.44f), style = stroke)
    val finger = Path().apply {
        moveTo(tip.x - s * 0.07f, s * 0.95f)
        lineTo(tip.x - s * 0.07f, tip.y)
        cubicTo(tip.x - s * 0.07f, tip.y - s * 0.10f, tip.x + s * 0.07f, tip.y - s * 0.10f, tip.x + s * 0.07f, tip.y)
        lineTo(tip.x + s * 0.07f, s * 0.55f)
        lineTo(s * 0.80f, s * 0.62f)
        cubicTo(s * 0.88f, s * 0.64f, s * 0.88f, s * 0.70f, s * 0.86f, s * 0.75f)
        lineTo(s * 0.78f, s * 0.95f)
    }
    drawPath(finger, tint, style = stroke)
}

private fun DrawScope.search(tint: Color, stroke: Stroke, s: Float) {
    // setas circulares (procurar de novo) com uma lupa no meio
    val r = s * 0.42f
    val box = Size(r * 2, r * 2)
    val tl = Offset(center.x - r, center.y - r)
    drawArc(tint, 200f, 110f, false, tl, box, style = stroke)
    drawArc(tint, 20f, 110f, false, tl, box, style = stroke)
    fun arrowAt(deg: Double, dir: Float) {
        val a = deg * PI / 180
        val p = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
        val t = Offset(-sin(a).toFloat() * dir, cos(a).toFloat() * dir) // tangente
        val n = Offset(cos(a).toFloat(), sin(a).toFloat())
        val len = s * 0.13f
        drawLine(tint, p, p - (t - n) * len * 0.7f, stroke.width, StrokeCap.Round)
        drawLine(tint, p, p - (t + n) * len * 0.7f, stroke.width, StrokeCap.Round)
    }
    arrowAt(310.0, 1f)
    arrowAt(130.0, 1f)
    val lens = Offset(center.x - s * 0.04f, center.y - s * 0.04f)
    drawCircle(tint, radius = s * 0.13f, center = lens, style = stroke)
    drawLine(tint, lens + Offset(s * 0.10f, s * 0.10f), lens + Offset(s * 0.19f, s * 0.19f), stroke.width, StrokeCap.Round)
}

private fun DrawScope.account(tint: Color, stroke: Stroke, s: Float) {
    val r = s * 0.44f
    drawCircle(tint, radius = r, center = center, style = stroke)
    drawCircle(tint, radius = s * 0.14f, center = Offset(center.x, center.y - s * 0.10f), style = stroke)
    // ombros, dentro do círculo
    drawArc(tint, 220f, 100f, false, Offset(center.x - s * 0.30f, center.y + s * 0.13f), Size(s * 0.60f, s * 0.50f), style = stroke)
}

/** Botão do menu: pílula cinza com ícone de contorno à esquerda e texto branco. */
@Composable
fun MenuButton(text: String, icon: MenuIcon, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(MenuSurface)
            .clickable(onClick = onClick)
            .padding(start = 11.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuIconView(icon, Palette.Text, 13.dp)
        Spacer(Modifier.width(7.dp))
        Text(text, color = Palette.Text, fontSize = 11.5.sp, maxLines = 1, softWrap = false)
    }
}
