package com.hermes.mobile.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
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
 * while [working]; otherwise the plain [idle] 1 dp border. Reduced motion → a steady,
 * stronger border without movement.
 */
@Composable
fun Modifier.workingBorder(working: Boolean, shape: Shape, idle: Color): Modifier {
    if (!working) return this.border(1.dp, idle, shape)
    val accent = HermesColors.Online
    if (LocalReducedMotion.current) return this.border(2.dp, accent, shape)
    val phase by rememberInfiniteTransition(label = "working-border").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
        label = "working-phase",
    )
    val dim = accent.copy(alpha = 0.22f)
    val stops: Array<Pair<Float, Color>> = Array(25) { i ->
        val x = i / 24f
        x to lerp(dim, accent, workingGlow(x, phase))
    }
    return this.border(2.dp, Brush.sweepGradient(*stops), shape)
}
