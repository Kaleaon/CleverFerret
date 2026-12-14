package com.universalmedialibrary.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.window.DialogProperties

private val ImpactCardCornerRadius = AppCornerRadius.Medium
private val ImpactCardPadding = AppSpacing.ListItemVerticalPadding
private val ImpactContentSpacing = AppSpacing.ListItemVerticalPadding
private val ImpactItemSpacing = AppSpacing.ExtraSmall

@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun ConfirmationDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    warningTint: Color = MaterialTheme.colorScheme.error,
    isPrimaryRecoveryAction: Boolean = false,
    icon: ImageVector? = Icons.Default.Warning,
    impactDetails: List<String> = emptyList(),
    isDestructive: Boolean = !isPrimaryRecoveryAction
) {
    val dismissFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { dismissFocusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true),
        icon = icon?.let { vector ->
            {
                Icon(
                    imageVector = vector,
                    contentDescription = null,
                    tint = if (isPrimaryRecoveryAction) MaterialTheme.colorScheme.primary else warningTint
                )
            }
        },
        title = {
            Text(
                text = title,
                color = if (isPrimaryRecoveryAction) MaterialTheme.colorScheme.onSurface else warningTint
            )
        },
        text = { ConfirmationDialogBody(message = message, impactDetails = impactDetails) },
        confirmButton = {
            ConfirmationDialogConfirmButton(
                confirmLabel = confirmLabel,
                onConfirm = onConfirm,
                warningTint = warningTint,
                isDestructive = isDestructive,
                isPrimaryRecoveryAction = isPrimaryRecoveryAction
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.focusRequester(dismissFocusRequester),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Text(text = dismissLabel)
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun ConfirmationDialogConfirmButton(
    confirmLabel: String,
    onConfirm: () -> Unit,
    warningTint: Color,
    isDestructive: Boolean,
    isPrimaryRecoveryAction: Boolean
) {
    if (isDestructive && !isPrimaryRecoveryAction) {
        Button(
            onClick = onConfirm,
            colors = ButtonDefaults.buttonColors(
                containerColor = warningTint,
                contentColor = MaterialTheme.colorScheme.onError
            )
        ) {
            Text(text = confirmLabel)
        }
    } else {
        TextButton(onClick = onConfirm) {
            Text(
                text = confirmLabel,
                color = if (isPrimaryRecoveryAction) MaterialTheme.colorScheme.primary else warningTint
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ConfirmationDialogBody(
    message: String,
    impactDetails: List<String>
) {
    Column(verticalArrangement = Arrangement.spacedBy(ImpactContentSpacing)) {
        Text(text = message)
        if (impactDetails.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(ImpactCardCornerRadius),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(
                    modifier = Modifier.padding(ImpactCardPadding),
                    verticalArrangement = Arrangement.spacedBy(ImpactItemSpacing)
                ) {
                    impactDetails.forEach { detail ->
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
