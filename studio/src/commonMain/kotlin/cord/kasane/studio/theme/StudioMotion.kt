package cord.kasane.studio.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring

/**
 * Studio motion (docs/design-system.md §9): springs, not tweens. Spatial springs for panels, sheets, stage and shape morphs,
 * critically damped effects springs for hover, press, selection, opacity and colour. [reduceMotion] turns movement into cuts.
 */
object StudioMotion {
    const val PANEL_WIDTH_MS = 220
    const val STAGE_OPEN_MS = 260
    const val PRESS_COMPRESSION = 0.02f
    const val TV_FOCUS_SCALE = 1.07f

    fun <T> spatial(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.82f, stiffness = 380f)

    fun <T> panel(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.9f, stiffness = 380f)

    fun <T> effects(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 1f, stiffness = 900f)
}
