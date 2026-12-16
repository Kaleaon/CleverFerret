package com.universalmedialibrary.ui.metadata.review

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.StagedFieldAlternative
import com.universalmedialibrary.data.local.entity.StagedFieldProvenance
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class MetadataReviewQueueScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun buildSampleState(
        isTitleLocked: Boolean = false,
        selectedCandidateForEdit: StagedMetadataCandidate? = null
    ): MetadataReviewQueueUiState {
        val candidate = StagedMetadataCandidate(
            candidateId = 42L,
            itemId = 101L,
            title = "Dune: Deluxe Edition",
            confidenceScore = 0.94f,
            source = "GOOGLE_BOOKS",
            mediaType = "BOOK"
        )
        val googleAlt = StagedFieldAlternative(
            source = "GOOGLE_BOOKS",
            value = "Dune: Deluxe Edition",
            confidence = 0.94,
            fetchedAtEpochMs = 1_700_000_000_000L
        )
        val openLibraryAlt = StagedFieldAlternative(
            source = "OPEN_LIBRARY",
            value = "Dune",
            confidence = 0.88,
            fetchedAtEpochMs = 1_700_000_000_000L
        )
        val titleDiff = FieldDiff(
            fieldName = "Title",
            currentValue = "dune_raw",
            proposedValue = "Dune: Deluxe Edition",
            isDifferent = true,
            section = DiffSection.COMMON,
            metadataField = MetadataField.TITLE,
            provenance = StagedFieldProvenance(
                source = "GOOGLE_BOOKS",
                confidence = 0.94,
                fetchedAtEpochMs = 1_700_000_000_000L
            ),
            alternatives = listOf(googleAlt, openLibraryAlt),
            isLocked = isTitleLocked
        )
        val item = CandidateDiffItem(
            candidate = candidate,
            currentMetadata = null,
            mediaItemName = "dune.epub",
            fieldDiffs = listOf(titleDiff),
            mediaType = "BOOK",
            mediaKind = MediaKindFilter.BOOK
        )
        return MetadataReviewQueueUiState(
            isLoading = false,
            candidateDiffs = listOf(item),
            totalPendingCount = 1,
            kindCounts = mapOf(MediaKindFilter.BOOK to 1),
            selectedCandidateForEdit = selectedCandidateForEdit
        )
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun displaysPerFieldProvenanceBadgeAndAllowsSelectingAlternativeChip() {
        var selectedField: MetadataField? = null
        var selectedAlt: StagedFieldAlternative? = null

        composeTestRule.setContent {
            MetadataReviewQueueScreen(
                state = buildSampleState(),
                onBackClick = {},
                onFilterChange = {},
                onApproveCandidate = {},
                onApproveAll = {},
                onDiscardCandidate = {},
                onDiscardAll = {},
                onSelectCandidateForEdit = {},
                onSaveAndApproveEdited = {},
                onSelectAlternative = { _, field, alt ->
                    selectedField = field
                    selectedAlt = alt
                }
            )
        }

        composeTestRule.onNodeWithText("Google Books · 94%").assertIsDisplayed()
        composeTestRule.onNodeWithText("Google Books (Selected)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open Library · 88%").assertIsDisplayed().performClick()

        assertThat(selectedField).isEqualTo(MetadataField.TITLE)
        assertThat(selectedAlt?.source).isEqualTo("OPEN_LIBRARY")
        assertThat(selectedAlt?.value).isEqualTo("Dune")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun tappingTrailingPadlockInvokesOnToggleFieldLock() {
        var toggledCandidateId: Long? = null
        var toggledField: MetadataField? = null

        composeTestRule.setContent {
            MetadataReviewQueueScreen(
                state = buildSampleState(isTitleLocked = false),
                onBackClick = {},
                onFilterChange = {},
                onApproveCandidate = {},
                onApproveAll = {},
                onDiscardCandidate = {},
                onDiscardAll = {},
                onSelectCandidateForEdit = {},
                onSaveAndApproveEdited = {},
                onToggleFieldLock = { candidateId, field ->
                    toggledCandidateId = candidateId
                    toggledField = field
                }
            )
        }

        composeTestRule.onNodeWithContentDescription("Lock Title").assertIsDisplayed().performClick()

        assertThat(toggledCandidateId).isEqualTo(42L)
        assertThat(toggledField).isEqualTo(MetadataField.TITLE)
    }

    @Test
    fun editCandidateDialogAllowsLockingEditedFieldsOnSave() {
        val candidate = StagedMetadataCandidate(
            candidateId = 42L,
            itemId = 101L,
            title = "Dune: Deluxe Edition",
            confidenceScore = 0.94f,
            source = "GOOGLE_BOOKS",
            mediaType = "BOOK"
        )
        var savedCandidate: StagedMetadataCandidate? = null
        var lockFlag: Boolean? = null

        composeTestRule.setContent {
            EditCandidateDialog(
                candidate = candidate,
                onDismiss = {},
                onSaveAndApprove = { edited, lock ->
                    savedCandidate = edited
                    lockFlag = lock
                }
            )
        }

        // Defaults to locked; toggle off and back on to verify interactive state
        val lockCheckbox = composeTestRule.onNodeWithText("Lock edited fields against future scans")
        lockCheckbox.assertIsDisplayed().performClick()
        lockCheckbox.performClick()
        composeTestRule.onNodeWithText("Save & Approve").performClick()

        assertThat(savedCandidate?.candidateId).isEqualTo(42L)
        assertThat(lockFlag).isTrue()
    }
}
