@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicReaderSlot

private const val TRANSITION_HINT_ALPHA = 0.72f
private const val TRANSITION_DIVIDER_ALPHA = 0.6f
private const val TRANSITION_GLOW_ALPHA = 0.35f

/**
 * Full-bleed chapter transition slot rendered between issues in a comic series queue.
 * Styled to match the approved Stitch Chapter Transition mockup using Material 3 semantic tokens.
 */
@Composable
fun ChapterTransitionPageContent(
    slot: ComicReaderSlot.ChapterTransitionPage,
    onContinueToNextIssue: () -> Unit,
    onReturnToPreviousPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceContainerLowColor = MaterialTheme.colorScheme.surfaceContainerLow
    val backgroundBrush = remember(surfaceColor, surfaceContainerLowColor) {
        Brush.verticalGradient(
            colors = listOf(
                surfaceColor,
                surfaceContainerLowColor.copy(alpha = TRANSITION_GLOW_ALPHA),
                surfaceColor
            )
        )
    }

    val metadataLabel = buildString {
        slot.nextIssuePageCount?.let { count ->
            append("$count pages · ")
        }
        append(if (slot.isNextIssueReady) "Ready offline" else "Preparing next chapter...")
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .padding(horizontal = CFSpacing.xl, vertical = CFSpacing.xxl),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            ChapterTransitionSummaryBlock(
                finishedTitle = slot.finishedIssue.title,
                nextTitle = slot.nextIssue.title,
                metadataLabel = metadataLabel
            )
            Spacer(modifier = Modifier.height(CFSpacing.xxl))
            ChapterTransitionActionsBlock(
                finishedTitle = slot.finishedIssue.title,
                nextTitle = slot.nextIssue.title,
                onContinueToNextIssue = onContinueToNextIssue,
                onReturnToPreviousPage = onReturnToPreviousPage
            )
        }
    }
}

@Composable
private fun ChapterTransitionSummaryBlock(
    finishedTitle: String,
    nextTitle: String,
    metadataLabel: String
) {
    Text(
        text = "FINISHED",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(CFSpacing.sm))
    Text(
        text = finishedTitle,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(CFSpacing.xl))
    HorizontalDivider(
        modifier = Modifier.width(CFSpacing.xxl),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = TRANSITION_DIVIDER_ALPHA)
    )
    Spacer(modifier = Modifier.height(CFSpacing.xl))
    Text(
        text = "UP NEXT",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(modifier = Modifier.height(CFSpacing.sm))
    Text(
        text = nextTitle,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(CFSpacing.xs))
    Text(
        text = metadataLabel,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center
    )
}

@Composable
private fun ChapterTransitionActionsBlock(
    finishedTitle: String,
    nextTitle: String,
    onContinueToNextIssue: () -> Unit,
    onReturnToPreviousPage: () -> Unit
) {
    Button(
        onClick = onContinueToNextIssue,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Continue to $nextTitle",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(vertical = CFSpacing.xs)
        )
    }
    Spacer(modifier = Modifier.height(CFSpacing.sm))
    TextButton(onClick = onReturnToPreviousPage) {
        Text(
            text = "Return to $finishedTitle",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(modifier = Modifier.height(CFSpacing.xxl))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CFSpacing.xs)
    ) {
        Text(
            text = "Swipe to enter $nextTitle",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = TRANSITION_HINT_ALPHA)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = TRANSITION_HINT_ALPHA)
        )
    }
}
