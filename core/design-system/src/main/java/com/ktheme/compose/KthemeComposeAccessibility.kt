package com.ktheme.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit

/**
 * Centralized Design System modifier extension for buttons.
 * Enforces standard button role and click labels for WCAG SC 4.1.2 compliance.
 */
fun Modifier.accessibleButton(
    onClickLabel: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
): Modifier = if (onClick != null) {
    this.clickable(
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = Role.Button,
        onClick = onClick
    )
} else {
    this.semantics(mergeDescendants = true) {
        role = Role.Button
        if (onClickLabel != null) {
            onClick(label = onClickLabel) { false }
        }
    }
}

/**
 * Centralized Design System modifier extension for chips, tags, and selectable controls.
 * Encapsulates selection state, role assignment, and interaction feedback.
 */
fun Modifier.accessibleSelectable(
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = Role.Tab,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null
): Modifier = if (onClick != null) {
    this.selectable(
        selected = selected,
        enabled = enabled,
        role = role ?: Role.Tab,
        onClick = onClick
    )
} else {
    this.semantics(mergeDescendants = true) {
        this.selected = selected
        if (role != null) {
            this.role = role
        }
        if (onClickLabel != null) {
            onClick(label = onClickLabel) { false }
        }
    }
}

/**
 * Centralized accessible toggle row primitive that wraps row layouts and child switches
 * into a single merged accessibility node with Role.Switch semantics.
 */
@Composable
fun AccessibleToggleRow(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit
) {
    val toggleModifier = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange
        )
    } else {
        Modifier.semantics(mergeDescendants = true) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        }
    }

    Row(
        modifier = modifier.then(toggleModifier),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
        content = content
    )
}

/**
 * Centralized rating group composable foundation that handles rating state calculations,
 * range semantics, and merged screen reader description text.
 */
@Composable
fun AccessibleRatingGroup(
    rating: Float?,
    maxStars: Int = 5,
    modifier: Modifier = Modifier,
    onRatingChange: ((Int?) -> Unit)? = null,
    starContent: @Composable (starIndex: Int, isFilled: Boolean) -> Unit
) {
    val displayRating = rating ?: 0f
    val formattedRating = if (displayRating % 1f == 0f) displayRating.toInt().toString() else displayRating.toString()
    val groupDescription = "$formattedRating out of $maxStars stars"

    Row(
        modifier = modifier.semantics(mergeDescendants = (onRatingChange == null)) {
            contentDescription = groupDescription
            if (onRatingChange != null) {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = displayRating,
                    range = 0f..maxStars.toFloat()
                )
            }
        },
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(maxStars) { index ->
            val starNumber = index + 1
            val isFilled = rating != null && starNumber <= rating
            starContent(index, isFilled)
        }
    }
}

/**
 * Enforces a minimum height while allowing containers to expand vertically when text scales
 * (WCAG 2.2 SC 1.4.4 Resize Text / Common Failure F69).
 * Thin zero-overhead wrapper around [Modifier.heightIn].
 */
fun Modifier.minScalableHeight(minHeight: Dp): Modifier = this.heightIn(min = minHeight)

/**
 * Resolves the default [TextOverflow] for [EllipsizedText]: uses [TextOverflow.Ellipsis]
 * whenever [maxLines] is bounded, avoiding silent clipping.
 */
internal fun defaultOverflowForMaxLines(maxLines: Int): TextOverflow =
    if (maxLines < Int.MAX_VALUE) TextOverflow.Ellipsis else TextOverflow.Clip

/**
 * Thin wrapper around Material 3 [Text] that defaults [overflow] to [TextOverflow.Ellipsis]
 * whenever [maxLines] is bounded, preventing silent text clipping under WCAG 2.2 SC 1.4.4.
 */
@Suppress("LongParameterList")
@Composable
fun EllipsizedText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = defaultOverflowForMaxLines(maxLines),
    softWrap: Boolean = true,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style
    )
}
