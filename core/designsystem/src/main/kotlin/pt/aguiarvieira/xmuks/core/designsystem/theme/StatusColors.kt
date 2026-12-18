package pt.aguiarvieira.xmuks.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.blend.Blend
import com.materialkolor.hct.Hct

/** A container colour and the colour of what sits on it. */
@Immutable
data class ContainerColors(
    val container: Color,
    val content: Color,
)

/**
 * Containers for fixed-meaning colours the scheme has no role for — success (green) and warning
 * (amber); error has its own. Each is harmonised toward the theme's primary, as M3 does for custom
 * colours, at the scheme's container tones: 90 with 10 on light, 30 with 90 on dark.
 */
@Immutable
class StatusColors internal constructor(
    val success: ContainerColors,
    val warning: ContainerColors,
) {
    companion object {
        private const val GREEN = 0xFF2E7D32
        private const val AMBER = 0xFFF9A825
        private const val DARK_SURFACE = 0.5f
        private const val LIGHT_CONTAINER = 90.0
        private const val LIGHT_CONTENT = 10.0
        private const val DARK_CONTAINER = 30.0
        private const val DARK_CONTENT = 90.0

        fun from(scheme: ColorScheme): StatusColors {
            val dark = scheme.surface.luminance() < DARK_SURFACE
            val primary = scheme.primary.toArgb()

            fun pair(source: Long): ContainerColors {
                val hct = Hct.fromInt(Blend.harmonize(source.toInt(), primary))
                val container = if (dark) DARK_CONTAINER else LIGHT_CONTAINER
                val content = if (dark) DARK_CONTENT else LIGHT_CONTENT
                return ContainerColors(Color(hct.withTone(container).toInt()), Color(hct.withTone(content).toInt()))
            }
            return StatusColors(pair(GREEN), pair(AMBER))
        }
    }
}

/** Success and warning containers in the current theme. */
@Composable
fun statusColors(): StatusColors {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) { StatusColors.from(scheme) }
}
