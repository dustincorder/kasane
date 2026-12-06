package cord.kasane.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive (MD3E) physics-based motion tokens shared across Android and Desktop.
 *
 * Splits strictly into:
 * - **Spatial** springs (native expressive spatial damping) for position, size, scale, and corner-radius morphing
 *   where subtle physical elasticity makes interactions feel alive and responsive.
 * - **Effects** springs (`ζ = 1.0`, critically damped) for alpha/color transitions where overshoot
 *   would cause visual flicker.
 */
object KasaneMotion {
    val scheme: androidx.compose.material3.MotionScheme = androidx.compose.material3.MotionScheme.expressive()
    fun <T> spatialFast(): FiniteAnimationSpec<T> =
        scheme.fastSpatialSpec()

    fun <T> spatialDefault(): FiniteAnimationSpec<T> =
        scheme.defaultSpatialSpec()

    fun <T> spatialSlow(): FiniteAnimationSpec<T> =
        scheme.slowSpatialSpec()

    fun <T> effectsFast(): FiniteAnimationSpec<T> =
        scheme.fastEffectsSpec()

    fun <T> effectsDefault(): FiniteAnimationSpec<T> =
        scheme.defaultEffectsSpec()

    val offsetSpatialDefault: FiniteAnimationSpec<IntOffset> =
        scheme.defaultSpatialSpec()

    val sizeSpatialDefault: FiniteAnimationSpec<IntSize> =
        scheme.defaultSpatialSpec()

    fun fadeInDefault(): EnterTransition = fadeIn(effectsDefault())
    fun fadeOutDefault(): ExitTransition = fadeOut(effectsDefault())

    fun overlaySlideUpEnter(): EnterTransition =
        slideInVertically(offsetSpatialDefault) { it / 5 } + fadeIn(effectsDefault())

    fun overlaySlideDownExit(): ExitTransition =
        slideOutVertically(offsetSpatialDefault) { it / 5 } + fadeOut(effectsFast())

    fun sidePaneExpandEnter(expandFrom: Alignment.Horizontal = Alignment.Start): EnterTransition =
        expandHorizontally(sizeSpatialDefault, expandFrom = expandFrom) + fadeIn(effectsDefault())

    fun sidePaneShrinkExit(shrinkTowards: Alignment.Horizontal = Alignment.Start): ExitTransition =
        shrinkHorizontally(sizeSpatialDefault, shrinkTowards = shrinkTowards) + fadeOut(effectsFast())

    fun drawerSlideRightEnter(): EnterTransition =
        slideInHorizontally(offsetSpatialDefault) { it } + fadeIn(effectsDefault())

    fun drawerSlideRightExit(): ExitTransition =
        slideOutHorizontally(offsetSpatialDefault) { it } + fadeOut(effectsFast())
}

/**
 * Tactile MD3E press squish: subtly compresses the element under pointer/finger press and
 * rebounds with [KasaneMotion.spatialFast] elasticity on release. Pure draw-layer transform;
 * zero layout thrashing.
 */
@Composable
fun Modifier.expressivePress(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.95f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = KasaneMotion.spatialFast(),
        label = "expressivePressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

