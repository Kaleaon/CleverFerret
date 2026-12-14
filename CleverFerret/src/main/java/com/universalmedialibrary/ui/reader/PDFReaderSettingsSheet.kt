package com.universalmedialibrary.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.universalmedialibrary.ui.components.AppSpacing

private const val SETTINGS_MIN_ZOOM = 0.5f
private const val SETTINGS_MAX_ZOOM = 5f
private const val SETTINGS_ZOOM_STEPS = 17
private const val PERCENT_MULTIPLIER = 100

@Suppress("LongParameterList", "LongMethod", "FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PDFReaderSettingsSheet(
    currentZoom: Float,
    zoomMode: ZoomMode,
    colorMode: PdfColorMode = PdfColorMode.DAY,
    autoMarginCrop: Boolean = false,
    onZoomChange: (Float) -> Unit,
    onZoomModeChange: (ZoomMode) -> Unit,
    onColorModeChange: (PdfColorMode) -> Unit = {},
    onAutoMarginCropChange: (Boolean) -> Unit = {},
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Large)
        ) {
            Text(
                text = "Reader Settings",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(AppSpacing.Large))

            // Color mode
            Text(
                text = "Color Mode",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(AppSpacing.Small))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)
            ) {
                PdfColorMode.entries.forEach { mode ->
                    FilterChip(
                        selected = colorMode == mode,
                        onClick = { onColorModeChange(mode) },
                        label = { Text(mode.displayName) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))

            // Auto margin crop
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto Margin Crop",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Trim blank outer borders to enlarge page text",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoMarginCrop,
                    onCheckedChange = onAutoMarginCropChange
                )
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))

            // Zoom level
            Text(
                text = "Zoom Level: ${(currentZoom * PERCENT_MULTIPLIER).toInt()}%",
                style = MaterialTheme.typography.titleMedium
            )
            Slider(
                value = currentZoom,
                onValueChange = onZoomChange,
                valueRange = SETTINGS_MIN_ZOOM..SETTINGS_MAX_ZOOM,
                steps = SETTINGS_ZOOM_STEPS,
                modifier = Modifier.padding(vertical = AppSpacing.Small)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("50%", style = MaterialTheme.typography.bodySmall)
                Text("500%", style = MaterialTheme.typography.bodySmall)
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))

            // Zoom mode
            Text(
                text = "Zoom Mode",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(AppSpacing.Small))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)
            ) {
                ZoomMode.entries.forEach { mode ->
                    FilterChip(
                        selected = zoomMode == mode,
                        onClick = { onZoomModeChange(mode) },
                        label = {
                            Text(
                                when (mode) {
                                    ZoomMode.FIT_WIDTH -> "Fit Width"
                                    ZoomMode.FIT_PAGE -> "Fit Page"
                                    ZoomMode.CUSTOM -> "Custom"
                                }
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppSpacing.ExtraLarge))
        }
    }
}
