package com.universalmedialibrary.ui.reader.typography

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.data.local.entity.CustomFontEntity

private val CHIP_SPACING = 8.dp
private val SECTION_SPACING = 8.dp
private val ICON_SIZE = 18.dp

data class ReaderFontPickerState(
    val selectedFontKey: String,
    val customFonts: List<CustomFontEntity>,
    val canUseBookSpecificScope: Boolean = false,
    val useBookSpecificScope: Boolean = false
)

data class ReaderFontPickerCallbacks(
    val onFontSelected: (String) -> Unit,
    val onImportFontClick: () -> Unit,
    val onScopeChange: (Boolean) -> Unit = {}
)

/**
 * Shared font picker used by both EPUBReaderScreen's ReaderSettingsDialog
 * and MediaReaderScreen's ReaderSettingsSheet.
 */
@Suppress("FunctionNaming")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderFontPicker(
    state: ReaderFontPickerState,
    callbacks: ReaderFontPickerCallbacks,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (state.canUseBookSpecificScope) {
            FontScopeSelector(
                useBookSpecificScope = state.useBookSpecificScope,
                onScopeChange = callbacks.onScopeChange
            )
            Spacer(modifier = Modifier.height(SECTION_SPACING))
        }

        Text(
            text = "Font Family",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(bottom = SECTION_SPACING)
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CHIP_SPACING),
            verticalArrangement = Arrangement.spacedBy(CHIP_SPACING)
        ) {
            ReaderFontConstants.builtInOptions.forEach { option ->
                FilterChip(
                    selected = ReaderFontResolver.isFontSelected(state.selectedFontKey, option.key),
                    onClick = { callbacks.onFontSelected(option.key) },
                    label = { Text(option.displayName) }
                )
            }

            state.customFonts.forEach { customFont ->
                FilterChip(
                    selected = ReaderFontResolver.isFontSelected(
                        selectedKey = state.selectedFontKey,
                        candidateKey = customFont.id,
                        customFont = customFont
                    ),
                    onClick = { callbacks.onFontSelected(customFont.id) },
                    label = { Text(customFont.displayName) }
                )
            }
        }

        Spacer(modifier = Modifier.height(SECTION_SPACING))

        OutlinedButton(
            onClick = callbacks.onImportFontClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(ICON_SIZE)
            )
            Spacer(modifier = Modifier.width(CHIP_SPACING))
            Text("Import Font (.ttf, .otf)")
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun FontScopeSelector(
    useBookSpecificScope: Boolean,
    onScopeChange: (Boolean) -> Unit
) {
    Text(
        text = "Apply Changes To",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(bottom = SECTION_SPACING)
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CHIP_SPACING)
    ) {
        FilterChip(
            selected = !useBookSpecificScope,
            onClick = { onScopeChange(false) },
            label = { Text("All Books") }
        )
        FilterChip(
            selected = useBookSpecificScope,
            onClick = { onScopeChange(true) },
            label = { Text("This Book") }
        )
    }
}
