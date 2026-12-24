package pt.aguiarvieira.xmuks.core.richtext

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A spoiler's cover over [path] (its text's lines): a rounded wash of [color] under a shimmer of
 * drifting dust. Made once per layout; drawing a frame allocates next to nothing.
 */
internal class SpoilerCover(
    private val path: Path,
    private val color: Color,
    density: Density,
) {
    private val dust: SpoilerDust
    private val wash = Paint()
    private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    init {
        with(density) {
            dust = SpoilerDust(path.getBounds(), STEP.dp.toPx(), DRIFT.dp.toPx())
            wash.pathEffect = PathEffect.cornerPathEffect(CORNER.dp.toPx())
            dot.strokeWidth = DOT.dp.toPx()
            dot.strokeCap = android.graphics.Paint.Cap.ROUND
        }
    }

    /** Draws it as it is at [millis], at [alpha] (1 hidden, fading to 0 as it's revealed). */
    fun draw(
        scope: DrawScope,
        millis: Long,
        alpha: Float,
    ) {
        dust.moveTo(millis)
        wash.color = color.copy(alpha = WASH_ALPHA * alpha)
        with(scope) {
            drawIntoCanvas { it.drawPath(path, wash) }
            clipPath(path) {
                drawIntoCanvas { canvas ->
                    LEVELS.forEachIndexed { level, strength ->
                        dot.color = color.copy(alpha = strength * alpha).toArgb()
                        canvas.nativeCanvas.drawPoints(dust.points[level], 0, dust.sizes[level], dot)
                    }
                }
            }
        }
    }

    private companion object {
        const val WASH_ALPHA = 0.1f
        const val CORNER = 4
        const val STEP = 3f
        const val DRIFT = 10f
        const val DOT = 1.3f

        /** How opaque dust is at each of [SpoilerDust]'s brightness levels. */
        val LEVELS = floatArrayOf(0.25f, 0.5f, 0.85f)
    }
}

/**
 * The dust in [bounds]: specks that each fade in, drift a little (up to half of [drift] either
 * way) and fade out, then start again somewhere else near. One lives in each [step]-sized cell, so
 * they cover evenly. Where a speck is depends only on the time, so there's no state to advance and
 * skipped frames don't matter.
 */
internal class SpoilerDust(
    private val bounds: Rect,
    step: Float,
    private val drift: Float,
) {
    /** A very long spoiler gets sparser dust, not ever more of it. */
    private val cell = max(step, sqrt(bounds.width * bounds.height / MAX_SPECKS))
    private val columns = ceil(bounds.width / cell).toInt()
    private val count = columns * ceil(bounds.height / cell).toInt()

    /** The specks as x, y pairs, by brightness (faintest first); [sizes] says how much is in use. */
    val points = Array(BRIGHTNESSES) { FloatArray(count * 2) }
    val sizes = IntArray(BRIGHTNESSES)

    fun moveTo(millis: Long) {
        sizes.fill(0)
        repeat(count) { i ->
            val seed = scramble(i + 1)
            val life = MIN_LIFE_MS + (seed and LIFE_MASK)
            val lived = millis + (seed ushr OFFSET_SHIFT)
            val age = (lived % life) / life.toFloat()
            // Another place and direction each time round.
            val random = scramble(seed + (lived / life).toInt())
            val x = i % columns + fraction(random)
            val y = i / columns + fraction(random ushr BYTE)
            val driftX = (fraction(random ushr 2 * BYTE) - CENTRE) * drift * age
            val driftY = (fraction(random ushr 3 * BYTE) - CENTRE) * drift * age
            // 0 at birth and death, 1 halfway.
            val brightness = PEAK * age * (1 - age)
            val level = (brightness * BRIGHTNESSES).toInt().coerceAtMost(BRIGHTNESSES - 1)
            val at = sizes[level]
            points[level][at] = bounds.left + x * cell + driftX
            points[level][at + 1] = bounds.top + y * cell + driftY
            sizes[level] = at + 2
        }
    }

    /** [bits]' lowest byte as 0..1. */
    private fun fraction(bits: Int) = (bits and BYTE_MASK) / BYTE_MASK.toFloat()

    /** An integer hash: near inputs give unrelated outputs. */
    private fun scramble(n: Int): Int {
        var h = n
        repeat(2) { h = (h xor (h ushr HASH_SHIFT)) * HASH }
        return h xor (h ushr HASH_SHIFT)
    }

    companion object {
        const val BRIGHTNESSES = 3
        const val MAX_SPECKS = 4_000
        private const val MIN_LIFE_MS = 800
        private const val LIFE_MASK = 0x3FF
        private const val OFFSET_SHIFT = 16
        private const val BYTE = 8
        private const val BYTE_MASK = 0xFF
        private const val CENTRE = 0.5f
        private const val PEAK = 4f
        private const val HASH_SHIFT = 16
        private const val HASH = 0x45D9F3B
    }
}
