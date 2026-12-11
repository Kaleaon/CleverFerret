package com.universalmedialibrary.ui.media.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.universalmedialibrary.ui.media.theme.MediaColors
import com.universalmedialibrary.ui.media.theme.MediaCorners
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import com.universalmedialibrary.ui.media.theme.MediaTypography

/**
 * Import/Export Screen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportScreen(
    state: ImportExportScreenState,
    onImport: (ImportExportType) -> Unit,
    onExport: (ImportExportType) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.background(MediaColors.Background),
        containerColor = MediaColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Import & Export",
                        style = MediaTypography.TitleMedium,
                        color = MediaColors.TextPrimary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = MediaColors.TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MediaColors.BackgroundElevated
                )
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(MediaSpacing.MD),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
        ) {
            // Import section
            item {
                Text(
                    text = "Import",
                    style = MediaTypography.TitleSmall,
                    color = MediaColors.TextSecondary,
                    modifier = Modifier.padding(vertical = MediaSpacing.SM)
                )
            }
            
            items(ImportExportType.entries.toTypedArray()) { type ->
                ImportExportCard(
                    type = type,
                    isImport = true,
                    onClick = { onImport(type) }
                )
            }
            
            // Export section
            item {
                Spacer(modifier = Modifier.height(MediaSpacing.MD))
                Text(
                    text = "Export",
                    style = MediaTypography.TitleSmall,
                    color = MediaColors.TextSecondary,
                    modifier = Modifier.padding(vertical = MediaSpacing.SM)
                )
            }
            
            items(ImportExportType.entries.toTypedArray()) { type ->
                ImportExportCard(
                    type = type,
                    isImport = false,
                    onClick = { onExport(type) }
                )
            }
        }
    }
}

@Composable
private fun ImportExportCard(
    type: ImportExportType,
    isImport: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MediaCorners.MD))
            .clickable(onClick = onClick),
        color = MediaColors.BackgroundElevated
    ) {
        Row(
            modifier = Modifier.padding(MediaSpacing.MD),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isImport) Icons.Default.FileUpload else Icons.Default.FileDownload,
                contentDescription = "Media image",
                tint = MediaColors.AccentPrimary
            )
            
            Spacer(modifier = Modifier.width(MediaSpacing.MD))
            
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${if (isImport) "Import" else "Export"} ${type.displayName}",
                    style = MediaTypography.BodyMedium,
                    color = MediaColors.TextPrimary
                )
                Text(
                    text = type.description,
                    style = MediaTypography.LabelSmall,
                    color = MediaColors.TextSecondary
                )
            }
            
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Media image",
                tint = MediaColors.TextTertiary
            )
        }
    }
}

// =============================================================================
// DATA MODELS
// =============================================================================

data class ImportExportScreenState(
    val isProcessing: Boolean = false
)

enum class ImportExportType(val displayName: String, val description: String) {
    CALIBRE_LIBRARY("Calibre Library", "Import books from Calibre"),
    OPML("OPML", "Import/Export podcast subscriptions"),
    GOODREADS("Goodreads", "Import reading list from Goodreads"),
    READING_PROGRESS("Reading Progress", "Backup reading positions"),
    BOOKMARKS("Bookmarks & Annotations", "Backup bookmarks and notes"),
    SETTINGS("App Settings", "Backup app configuration")
}
