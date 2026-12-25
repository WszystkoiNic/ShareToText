// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath

private val SMALL = 56.dp
private val LARGE = 80.dp

/** The photo shines through the buttons, but not so much that their icons get hard to see. */
private const val OPACITY = 0.82f

/** Floating buttons for the photo. Those that need text pop out of the loading indicator once there is some. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Controls(
    state: OcrState,
    onCopyAll: (String) -> Unit,
    onShowText: () -> Unit,
    onShare: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.heightIn(min = LARGE),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShapeButton(
            R.drawable.close, R.string.close, onClose, MaterialShapes.Circle, MaterialShapes.Cookie4Sided,
            colors.surfaceContainerHighest, colors.onSurface,
        )
        val status = when (state) {
            OcrState.Loading -> stringResource(R.string.reading)
            is OcrState.Done -> stringResource(R.string.text_ready)
            is OcrState.Message -> stringResource(state.text)
        }
        // Screen readers say it whenever it changes.
        val tell: SemanticsPropertyReceiver.() -> Unit = {
            liveRegion = LiveRegionMode.Polite
            contentDescription = status
        }
        AnimatedContent(
            targetState = state,
            // Without buttons inside, this is one thing for a screen reader and not a box with a text of its own.
            modifier = if (state is OcrState.Done) Modifier.semantics(properties = tell) else Modifier.clearAndSetSemantics(tell),
            contentAlignment = Alignment.Center,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.4f)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.4f)) using
                    SizeTransform(clip = false) { _, _ -> motion.defaultSpatialSpec() }
            },
        ) { current ->
            when (current) {
                OcrState.Loading -> ContainedLoadingIndicator(
                    modifier = Modifier.size(LARGE),
                    containerColor = colors.primaryContainer.copy(alpha = OPACITY),
                )
                is OcrState.Message -> Surface(
                    shape = CircleShape,
                    color = colors.surfaceContainerHighest.copy(alpha = OPACITY),
                    contentColor = colors.onSurface,
                ) {
                    Text(stringResource(current.text), Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
                }
                is OcrState.Done -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShapeButton(
                        R.drawable.share, R.string.share, { onShare(current.text) },
                        MaterialShapes.Cookie4Sided, MaterialShapes.Circle,
                        colors.tertiaryContainer, colors.onTertiaryContainer,
                    )
                    ShapeButton(
                        R.drawable.notes, R.string.show_text, onShowText,
                        MaterialShapes.Square, MaterialShapes.Circle,
                        colors.secondaryContainer, colors.onSecondaryContainer,
                    )
                    ShapeButton(
                        R.drawable.copy_all, R.string.copy_all, { onCopyAll(current.text) },
                        MaterialShapes.Cookie9Sided, MaterialShapes.SoftBurst,
                        colors.primary, colors.onPrimary, large = true,
                    )
                }
            }
        }
    }
}

/** An icon button that changes its shape while it is pressed, and tells its name when it is held. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ShapeButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    shape: RoundedPolygon,
    pressedShape: RoundedPolygon,
    color: Color,
    iconColor: Color,
    large: Boolean = false,
) {
    val name = stringResource(label)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val progress by animateFloatAsState(if (pressed) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    val morph = remember(shape, pressedShape) { Morph(shape, pressedShape) }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        // The standard color is nearly black, just like the screen.
        tooltip = {
            PlainTooltip(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) { Text(name) }
        },
        state = rememberTooltipState(),
    ) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(if (large) LARGE else SMALL),
            shape = remember(morph, progress) { MorphShape(morph, progress) },
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = color.copy(alpha = OPACITY),
                contentColor = iconColor,
            ),
            interactionSource = interactions,
        ) {
            Icon(painterResource(icon), name, Modifier.size(if (large) 32.dp else 24.dp))
        }
    }
}

/** A shape on its way from one polygon to another. Both are one unit wide and high. */
private class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = morph.toPath(progress).asComposePath()
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}
