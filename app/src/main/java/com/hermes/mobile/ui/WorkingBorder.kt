package com.hermes.mobile.ui

import android.graphics.Matrix
import android.graphics.SweepGradient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesColors
import kotlin.math.abs

/**
 * Brightness (0..1) of the moving highlight at position [x] of the border when the
 * highlight's centre is at [phase]; both are fractions of the way round. Pure, tested.
 */
internal fun workingGlow(x: Float, phase: Float, width: Float = 0.22f): Float {
    val d = abs(((x - phase + 1.5f) % 1f) - 0.5f) // circular distance, 0..0.5
    return (1f - d / width).coerceIn(0f, 1f)
}

/**
 * Card border that shows a conversation is running: a bright arc travels round the card
 * while [working]; otherwise the plain [idle] 1 dp border. Reduced motion -> a steady,
 * stronger border without movement.
 *
 * Performance: [phaseState] is read ONLY inside the draw lambda (never during composition),
 * and the [SweepGradient] + [Matrix] are cached in [drawWithCache], yielding 0 recompositions
 * and 0 allocations per frame on 120 Hz displays.
 */
@Composable
fun Modifier.workingBorder(working: Boolean, shape: Shape, idle: Color): Modifier {
    if (!working) return this.border(1.dp, idle, shape)
    val accent = HermesColors.Online
    if (LocalReducedMotion.current) return this.border(2.dp, accent, shape)
    val phaseState = rememberInfiniteTransition(label = "working-border").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "working-phase",
    )
    return this.drawWithCache {
        val strokePx = 2.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val dim = accent.copy(alpha = 0.22f)
        val steps = 25
        val colors = IntArray(steps) { i ->
            lerp(dim, accent, workingGlow(i / 24f, 0f)).toArgb()
        }
        val positions = FloatArray(steps) { i -> i / 24f }
        val shader = SweepGradient(cx, cy, colors, positions)
        val matrix = Matrix()
        val brush = ShaderBrush(shader)
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke(width = strokePx)
        onDrawWithContent {
            drawContent()
            matrix.setRotate(phaseState.value * 360f, cx, cy)
            shader.setLocalMatrix(matrix)
            drawOutline(outline = outline, brush = brush, style = stroke)
        }
    }
}
