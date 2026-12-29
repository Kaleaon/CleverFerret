package com.cleverferret.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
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
import com.ktheme.compose.AccessibleRatingGroup as KthemeAccessibleRatingGroup
import com.ktheme.compose.AccessibleToggleRow as KthemeAccessibleToggleRow
import com.ktheme.compose.EllipsizedText as KthemeEllipsizedText
import com.ktheme.compose.accessibleButton as kthemeAccessibleButton
import com.ktheme.compose.accessibleSelectable as kthemeAccessibleSelectable
import com.ktheme.compose.minScalableHeight as kthemeMinScalableHeight

fun Modifier.accessibleButton(
    onClickLabel: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
): Modifier = kthemeAccessibleButton(
    onClickLabel = onClickLabel,
    enabled = enabled,
    onClick = onClick
)

fun Modifier.accessibleSelectable(
    selected: Boolean,
    enabled: Boolean = true,
    role: Role? = Role.Tab,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null
): Modifier = kthemeAccessibleSelectable(
    selected = selected,
    enabled = enabled,
    role = role,
    onClickLabel = onClickLabel,
    onClick = onClick
)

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
    KthemeAccessibleToggleRow(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
        content = content
    )
}

@Composable
fun AccessibleRatingGroup(
    rating: Float?,
    maxStars: Int = 5,
    modifier: Modifier = Modifier,
    onRatingChange: ((Int?) -> Unit)? = null,
    starContent: @Composable (starIndex: Int, isFilled: Boolean) -> Unit
) {
    KthemeAccessibleRatingGroup(
        rating = rating,
        maxStars = maxStars,
        modifier = modifier,
        onRatingChange = onRatingChange,
        starContent = starContent
    )
}

fun Modifier.minScalableHeight(minHeight: Dp): Modifier = kthemeMinScalableHeight(minHeight)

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
    overflow: TextOverflow = if (maxLines < Int.MAX_VALUE) TextOverflow.Ellipsis else TextOverflow.Clip,
    softWrap: Boolean = true,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current
) {
    KthemeEllipsizedText(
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
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style
    )
}
