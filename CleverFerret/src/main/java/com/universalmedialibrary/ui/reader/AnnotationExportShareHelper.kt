package com.universalmedialibrary.ui.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.universalmedialibrary.services.reader.AnnotationExportFormat
import com.universalmedialibrary.services.reader.AnnotationService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val TAG = "AnnotationExportShare"

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AnnotationServiceEntryPoint {
    fun annotationService(): AnnotationService
}

internal fun resolveDocumentItemId(uriString: String): Long {
    val code = uriString.hashCode().toLong()
    return if (code == Long.MIN_VALUE) 0L else abs(code)
}

internal fun resolveAnnotationService(context: Context): AnnotationService? {
    return try {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            AnnotationServiceEntryPoint::class.java
        ).annotationService()
    } catch (e: IllegalStateException) {
        Log.w(TAG, "AnnotationService unavailable in current application context", e)
        null
    }
}

internal fun createAnnotationShareIntent(
    content: String,
    bookTitle: String,
    format: AnnotationExportFormat
): Intent {
    val cleanTitle = bookTitle.ifBlank { "Annotations" }
    val formatLabel = when (format) {
        AnnotationExportFormat.MARKDOWN -> "Markdown"
        AnnotationExportFormat.PLAIN_TEXT -> "Plain Text"
    }
    return Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "$cleanTitle - Annotations ($formatLabel)")
        putExtra(Intent.EXTRA_TEXT, content)
    }
}

internal fun shareExportedAnnotations(
    context: Context,
    content: String,
    bookTitle: String,
    format: AnnotationExportFormat
) {
    if (content.isBlank()) {
        Toast.makeText(context, "No annotations to export", Toast.LENGTH_SHORT).show()
        return
    }
    val sendIntent = createAnnotationShareIntent(content, bookTitle, format)
    val chooserTitle = when (format) {
        AnnotationExportFormat.MARKDOWN -> "Export annotations as Markdown"
        AnnotationExportFormat.PLAIN_TEXT -> "Export annotations as Plain Text"
    }
    try {
        context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No application found to share exported annotations", e)
        Toast.makeText(context, "No app available to share annotations", Toast.LENGTH_SHORT).show()
    }
}

@Suppress("FunctionNaming")
@Composable
internal fun AnnotationExportMenuButton(
    context: Context,
    bookTitle: String,
    onExport: suspend (AnnotationExportFormat) -> String
) {
    val coroutineScope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = "Export Annotations"
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("Export as Markdown") },
                onClick = {
                    expanded = false
                    coroutineScope.launch {
                        val exported = onExport(AnnotationExportFormat.MARKDOWN)
                        shareExportedAnnotations(
                            context = context,
                            content = exported,
                            bookTitle = bookTitle,
                            format = AnnotationExportFormat.MARKDOWN
                        )
                    }
                }
            )
            DropdownMenuItem(
                text = { Text("Export as Plain Text") },
                onClick = {
                    expanded = false
                    coroutineScope.launch {
                        val exported = onExport(AnnotationExportFormat.PLAIN_TEXT)
                        shareExportedAnnotations(
                            context = context,
                            content = exported,
                            bookTitle = bookTitle,
                            format = AnnotationExportFormat.PLAIN_TEXT
                        )
                    }
                }
            )
        }
    }
}
