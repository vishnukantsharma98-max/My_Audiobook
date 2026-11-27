package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalNeuColors
import com.example.ui.theme.TabularTimerStyle
import kotlin.math.roundToInt

/**
 * Core Minimal Neubrutalist container: crisp 2dp border + hard solid offset shadow, zero blur.
 */
@Composable
fun NeuCard(
    modifier: Modifier = Modifier,
    backgroundColor: Color = LocalNeuColors.current.cardSurface,
    borderColor: Color = LocalNeuColors.current.border,
    shadowColor: Color = LocalNeuColors.current.shadow,
    cornerRadius: Dp = 12.dp,
    shadowOffset: Dp = 3.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shift = if (onClick != null && isPressed) shadowOffset else 0.dp

    Box(
        modifier = modifier
            .padding(end = shadowOffset, bottom = shadowOffset)
            .drawBehind {
                val offsetPx = shadowOffset.toPx()
                val radiusPx = cornerRadius.toPx()
                drawRoundRect(
                    color = shadowColor,
                    topLeft = Offset(offsetPx, offsetPx),
                    size = size,
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset(x = shift, y = shift)
                .clip(shape)
                .background(backgroundColor, shape)
                .border(2.dp, borderColor, shape)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick
                        )
                    } else {
                        Modifier
                    }
                ),
            content = content
        )
    }
}

/**
 * Tactile Minimal Neubrutalist button with 2dp border, hard offset shadow, and press-in offset.
 */
@Composable
fun NeuButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backgroundColor: Color = MaterialTheme.colorScheme.primary,
    borderColor: Color = LocalNeuColors.current.border,
    shadowColor: Color = LocalNeuColors.current.primaryShadow,
    cornerRadius: Dp = 12.dp,
    shadowOffset: Dp = 3.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shift = if (enabled && isPressed) shadowOffset else 0.dp

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .padding(end = shadowOffset, bottom = shadowOffset)
            .drawBehind {
                val offsetPx = shadowOffset.toPx()
                val radiusPx = cornerRadius.toPx()
                drawRoundRect(
                    color = shadowColor,
                    topLeft = Offset(offsetPx, offsetPx),
                    size = size,
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = shift, y = shift)
                .clip(shape)
                .background(backgroundColor, shape)
                .border(2.dp, borderColor, shape)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * Compact square/rounded Neubrutalist icon button (always >= 48dp touch area).
 */
@Composable
fun NeuIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    enabled: Boolean = true,
    backgroundColor: Color = LocalNeuColors.current.cardSurface,
    borderColor: Color = LocalNeuColors.current.border,
    shadowColor: Color = LocalNeuColors.current.shadow,
    cornerRadius: Dp = 10.dp,
    shadowOffset: Dp = 2.5.dp,
    content: @Composable BoxScope.() -> Unit
) {
    NeuButton(
        onClick = onClick,
        modifier = modifier.size(size),
        enabled = enabled,
        backgroundColor = backgroundColor,
        borderColor = borderColor,
        shadowColor = shadowColor,
        cornerRadius = cornerRadius,
        shadowOffset = shadowOffset,
        content = content
    )
}

/**
 * Custom Minimal Neubrutalist horizontal slider with bold 2dp track, visible tick marks,
 * responsive lag-free thumb dragging, and crisp value readout pill.
 */
@Composable
fun NeuTickSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    majorTickStep: Float,
    minorTickStep: Float,
    formattedValue: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    defaultValue: Float? = null,
    sliderTestTag: String = "neu_slider"
) {
    val neuColors = LocalNeuColors.current
    val activeFillColor = MaterialTheme.colorScheme.primary
    val borderColor = neuColors.border
    val trackColor = neuColors.trackBackground
    val thumbFillColor = neuColors.cardSurface
    val shadowColor = neuColors.shadow

    var isDragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(value) }
    val displayValue = if (isDragging) dragValue else value

    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentEnabled by rememberUpdatedState(enabled)

    fun snapToStep(raw: Float): Float {
        val clamped = raw.coerceIn(valueRange.start, valueRange.endInclusive)
        val steps = ((clamped - valueRange.start) / step).roundToInt()
        return (valueRange.start + steps * step).coerceIn(valueRange.start, valueRange.endInclusive)
    }

    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((displayValue - valueRange.start) / span).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.42f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (enabled) activeFillColor else trackColor)
                    .border(2.dp, borderColor, RoundedCornerShape(8.dp))
                    .then(
                        if (enabled && defaultValue != null) {
                            Modifier.clickable {
                                dragValue = defaultValue
                                currentOnValueChange(defaultValue)
                                currentOnValueChangeFinished(defaultValue)
                            }
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(
                    text = formattedValue,
                    style = TabularTimerStyle,
                    color = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .testTag(sliderTestTag)
                .pointerInput(valueRange, step, enabled) {
                    if (!currentEnabled) return@pointerInput
                    detectTapGestures { offset ->
                        val thumbHalfPx = 11.dp.toPx()
                        val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                        val rawFraction = ((offset.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                        val snapped = snapToStep(valueRange.start + rawFraction * span)
                        dragValue = snapped
                        currentOnValueChange(snapped)
                        currentOnValueChangeFinished(snapped)
                    }
                }
                .pointerInput(valueRange, step, enabled) {
                    if (!currentEnabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            val thumbHalfPx = 11.dp.toPx()
                            val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                            val rawFraction = ((offset.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                            val snapped = snapToStep(valueRange.start + rawFraction * span)
                            dragValue = snapped
                            currentOnValueChange(snapped)
                        },
                        onDragEnd = {
                            val finalVal = dragValue
                            isDragging = false
                            currentOnValueChangeFinished(finalVal)
                        },
                        onDragCancel = {
                            val finalVal = dragValue
                            isDragging = false
                            currentOnValueChangeFinished(finalVal)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val thumbHalfPx = 11.dp.toPx()
                            val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                            val rawFraction = ((change.position.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                            val snapped = snapToStep(valueRange.start + rawFraction * span)
                            if (snapped != dragValue) {
                                dragValue = snapped
                                currentOnValueChange(snapped)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                val borderStrokePx = 2.dp.toPx()
                val thumbWidthPx = 20.dp.toPx()
                val thumbHeightPx = 26.dp.toPx()
                val thumbHalfPx = thumbWidthPx / 2f
                val trackHeightPx = 12.dp.toPx()
                val trackLeft = thumbHalfPx
                val trackRight = size.width - thumbHalfPx
                val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
                val centerY = size.height / 2f
                val trackTop = centerY - trackHeightPx / 2f
                val trackRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())

                // Base track fill
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(trackLeft, trackTop),
                    size = Size(trackWidth, trackHeightPx),
                    cornerRadius = trackRadius
                )

                // Active yellow fill
                val activeWidth = (trackWidth * fraction).coerceIn(0f, trackWidth)
                if (activeWidth > 0f) {
                    drawRoundRect(
                        color = activeFillColor,
                        topLeft = Offset(trackLeft, trackTop),
                        size = Size(activeWidth, trackHeightPx),
                        cornerRadius = trackRadius
                    )
                }

                // Tick marks along the track
                var tickVal = valueRange.start
                while (tickVal <= valueRange.endInclusive + 0.001f) {
                    val tickFraction = ((tickVal - valueRange.start) / span).coerceIn(0f, 1f)
                    val x = trackLeft + tickFraction * trackWidth
                    val distToMajor = kotlin.math.abs(
                        ((tickVal - valueRange.start) / majorTickStep) -
                            ((tickVal - valueRange.start) / majorTickStep).roundToInt()
                    )
                    val isMajor = distToMajor < 0.02f
                    val tickHalfHeight = if (isMajor) 5.5.dp.toPx() else 3.dp.toPx()
                    val tickStroke = if (isMajor) 1.8.dp.toPx() else 1.2.dp.toPx()
                    drawLine(
                        color = borderColor.copy(alpha = if (isMajor) 0.85f else 0.45f),
                        start = Offset(x, centerY - tickHalfHeight),
                        end = Offset(x, centerY + tickHalfHeight),
                        strokeWidth = tickStroke
                    )
                    tickVal += minorTickStep
                }

                // Outer 2dp track border
                drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(trackLeft, trackTop),
                    size = Size(trackWidth, trackHeightPx),
                    cornerRadius = trackRadius,
                    style = Stroke(width = borderStrokePx)
                )

                // Thumb hard offset shadow
                val thumbCenterX = trackLeft + activeWidth
                val thumbLeft = thumbCenterX - thumbHalfPx
                val thumbTop = centerY - thumbHeightPx / 2f
                val thumbRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                val thumbShadowPx = 2.dp.toPx()

                drawRoundRect(
                    color = shadowColor,
                    topLeft = Offset(thumbLeft + thumbShadowPx, thumbTop + thumbShadowPx),
                    size = Size(thumbWidthPx, thumbHeightPx),
                    cornerRadius = thumbRadius
                )

                // Thumb body
                drawRoundRect(
                    color = thumbFillColor,
                    topLeft = Offset(thumbLeft, thumbTop),
                    size = Size(thumbWidthPx, thumbHeightPx),
                    cornerRadius = thumbRadius
                )

                // Thumb 2dp border
                drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(thumbLeft, thumbTop),
                    size = Size(thumbWidthPx, thumbHeightPx),
                    cornerRadius = thumbRadius,
                    style = Stroke(width = borderStrokePx)
                )

                // Center grip line on thumb
                drawLine(
                    color = borderColor,
                    start = Offset(thumbCenterX, thumbTop + 6.dp.toPx()),
                    end = Offset(thumbCenterX, thumbTop + thumbHeightPx - 6.dp.toPx()),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}

/**
 * Bold Minimal Neubrutalist draggable timeline progress scrubber for audio playback.
 */
@Composable
fun NeuProgressScrubber(
    progress: Float,
    onProgressChange: (Float) -> Unit,
    onProgressChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    testTagName: String = "player_progress_slider"
) {
    val neuColors = LocalNeuColors.current
    val activeFillColor = MaterialTheme.colorScheme.primary
    val borderColor = neuColors.border
    val trackColor = neuColors.trackBackground
    val thumbFillColor = neuColors.cardSurface
    val shadowColor = neuColors.shadow

    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val shownProgress = if (isDragging) dragProgress else progress.coerceIn(0f, 1f)

    val currentOnChange by rememberUpdatedState(onProgressChange)
    val currentOnFinished by rememberUpdatedState(onProgressChangeFinished)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .testTag(testTagName)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val thumbHalfPx = 10.dp.toPx()
                    val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                    val target = ((offset.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                    dragProgress = target
                    currentOnChange(target)
                    currentOnFinished(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val thumbHalfPx = 10.dp.toPx()
                        val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                        val target = ((offset.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                        dragProgress = target
                        currentOnChange(target)
                    },
                    onDragEnd = {
                        val target = dragProgress
                        isDragging = false
                        currentOnFinished(target)
                    },
                    onDragCancel = {
                        val target = dragProgress
                        isDragging = false
                        currentOnFinished(target)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val thumbHalfPx = 10.dp.toPx()
                        val usableWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
                        val target = ((change.position.x - thumbHalfPx) / usableWidth).coerceIn(0f, 1f)
                        dragProgress = target
                        currentOnChange(target)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            val borderStrokePx = 2.dp.toPx()
            val thumbWidthPx = 18.dp.toPx()
            val thumbHeightPx = 24.dp.toPx()
            val thumbHalfPx = thumbWidthPx / 2f
            val trackHeightPx = 12.dp.toPx()
            val trackLeft = thumbHalfPx
            val trackWidth = (size.width - thumbHalfPx * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackTop = centerY - trackHeightPx / 2f
            val trackRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(trackLeft, trackTop),
                size = Size(trackWidth, trackHeightPx),
                cornerRadius = trackRadius
            )

            val activeWidth = trackWidth * shownProgress
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = activeFillColor,
                    topLeft = Offset(trackLeft, trackTop),
                    size = Size(activeWidth, trackHeightPx),
                    cornerRadius = trackRadius
                )
            }

            drawRoundRect(
                color = borderColor,
                topLeft = Offset(trackLeft, trackTop),
                size = Size(trackWidth, trackHeightPx),
                cornerRadius = trackRadius,
                style = Stroke(width = borderStrokePx)
            )

            val thumbLeft = trackLeft + activeWidth - thumbHalfPx
            val thumbTop = centerY - thumbHeightPx / 2f
            val thumbRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            val shadowPx = 2.dp.toPx()

            drawRoundRect(
                color = shadowColor,
                topLeft = Offset(thumbLeft + shadowPx, thumbTop + shadowPx),
                size = Size(thumbWidthPx, thumbHeightPx),
                cornerRadius = thumbRadius
            )
            drawRoundRect(
                color = thumbFillColor,
                topLeft = Offset(thumbLeft, thumbTop),
                size = Size(thumbWidthPx, thumbHeightPx),
                cornerRadius = thumbRadius
            )
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(thumbLeft, thumbTop),
                size = Size(thumbWidthPx, thumbHeightPx),
                cornerRadius = thumbRadius,
                style = Stroke(width = borderStrokePx)
            )
        }
    }
}
