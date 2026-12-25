package cord.kasane.studio.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import cord.kasane.studio.resources.Res
import cord.kasane.studio.resources.onest_variable
import org.jetbrains.compose.resources.Font

/** Variable font axes of one role (docs/design-system.md §2). */
data class StudioAxes(val wght: Int, val wdth: Float = 100f, val opsz: Float = 18f)

/** Role definitions shared by the type builder and by tests: name, axes, size, line height, tracking, tabular figures. */
data class StudioRoleSpec(val name: String, val axes: StudioAxes, val size: Float, val line: Float, val tracking: Float = 0f, val tnum: Boolean = false)

object StudioRoles {
    val all = listOf(
        StudioRoleSpec("hero", StudioAxes(740, 116f, 144f), 34f, 38f, -0.02f),
        StudioRoleSpec("h1", StudioAxes(700, 114f, 96f), 26f, 30f, -0.015f),
        StudioRoleSpec("stage", StudioAxes(760, 112f, 72f), 27f, 32f, -0.01f),
        StudioRoleSpec("h2", StudioAxes(680, 112f, 32f), 20f, 24f, -0.01f),
        StudioRoleSpec("titleW", StudioAxes(550, 114f, 20f), 16f, 21f),
        StudioRoleSpec("title", StudioAxes(500, 103f, 18f), 16f, 21f),
        StudioRoleSpec("body", StudioAxes(400, 100f, 14f), 14f, 19f),
        StudioRoleSpec("small", StudioAxes(400, 100f, 12f), 13f, 17f, 0f, true),
        StudioRoleSpec("label", StudioAxes(500, 104f, 12f), 13f, 16f, 0f, true),
        StudioRoleSpec("tiny", StudioAxes(450, 104f, 10f), 11f, 14f, 0.01f, true),
        StudioRoleSpec("code", StudioAxes(600, 72f, 12f), 11f, 13f, 0.05f, true),
    )
}

/**
 * Type roles. [scale] multiplies every size (desktop interface scale, 1.22 on TV); Android passes 1f and relies on sp.
 * Line height is part of the role; text never shrinks to fit.
 */
@Immutable
class StudioType(val scale: Float, private val styles: Map<String, TextStyle>) {
    operator fun get(name: String): TextStyle = styles.getValue(name)
    val hero get() = this["hero"]
    val h1 get() = this["h1"]
    val stage get() = this["stage"]
    val h2 get() = this["h2"]
    val titleW get() = this["titleW"]
    val title get() = this["title"]
    val body get() = this["body"]
    val small get() = this["small"]
    val label get() = this["label"]
    val tiny get() = this["tiny"]
    val code get() = this["code"]
    val names: Set<String> get() = styles.keys
    override fun equals(other: Any?) = other is StudioType && other.scale == scale && other.styles == styles
    override fun hashCode() = 31 * scale.hashCode() + styles.hashCode()
}

@OptIn(ExperimentalTextApi::class)
@Composable
private fun onestFamily(axes: StudioAxes): FontFamily {
    val w = axes.wght.coerceIn(100, 900)
    return FontFamily(
        Font(
            Res.font.onest_variable, FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w)),
        ),
    )
}

/** Builds the type roles with the bundled Onest variable font. Scripts the font lacks fall back to the platform font. */
@Composable
fun rememberStudioType(scale: Float = 1f): StudioType {
    val weights = remember { StudioRoles.all.map { it.axes.wght.coerceIn(100, 900) }.distinct() }
    val familiesByWeight = weights.associateWith { w -> onestFamily(StudioAxes(w)) }
    return remember(scale, familiesByWeight) {
        StudioType(scale, StudioRoles.all.associate { r ->
            val w = r.axes.wght.coerceIn(100, 900)
            r.name to TextStyle(
                fontFamily = familiesByWeight.getValue(w), fontWeight = FontWeight(w),
                fontSize = (r.size * scale).sp, lineHeight = (r.line * scale).sp,
                letterSpacing = r.tracking.em, fontFeatureSettings = if (r.tnum) "tnum" else null,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            )
        })
    }
}
