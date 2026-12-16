package com.universalmedialibrary.services.metadata

import com.universalmedialibrary.data.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataNetworkPolicyTest {

    @Test
    fun `default fresh-install state blocks auto-fetch and allows user-initiated lookups`() = runTest {
        val settingsRepository = mockk<SettingsRepository>()
        every { settingsRepository.offlineOnlyModeFlow } returns MutableStateFlow(false)
        every { settingsRepository.autoFetchMetadataFlow } returns MutableStateFlow(false)
        every { settingsRepository.preferEmbeddedMetadataFlow } returns MutableStateFlow(true)

        val policy = MetadataNetworkPolicy(settingsRepository)

        assertFalse(policy.isOfflineOnlyMode())
        assertFalse(policy.isOfflineOnlyModeBlocking())
        assertFalse(policy.canAutoFetchRemoteMetadata())
        assertFalse(policy.canFetchRemoteMetadata(isUserInitiated = false))
        assertTrue(policy.canFetchRemoteMetadata(isUserInitiated = true))
        assertTrue(policy.shouldPreferEmbeddedMetadata())
    }

    @Test
    fun `offline-only mode blocks both automatic and user-initiated lookups even when auto-fetch is true`() = runTest {
        val offlineFlow = MutableStateFlow(true)
        val autoFetchFlow = MutableStateFlow(true)
        val preferEmbeddedFlow = MutableStateFlow(false)

        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = offlineFlow,
            autoFetchMetadataFlow = autoFetchFlow,
            preferEmbeddedMetadataFlow = preferEmbeddedFlow
        )

        assertTrue(policy.isOfflineOnlyMode())
        assertTrue(policy.isOfflineOnlyModeBlocking())
        assertFalse(policy.canAutoFetchRemoteMetadata())
        assertFalse(policy.canFetchRemoteMetadata(isUserInitiated = false))
        assertFalse(policy.canFetchRemoteMetadata(isUserInitiated = true))
        assertFalse(policy.shouldPreferEmbeddedMetadata())
    }

    @Test
    fun `disabling offline-only mode with auto-fetch enabled allows both automatic and user-initiated lookups`() = runTest {
        val offlineFlow = MutableStateFlow(true)
        val autoFetchFlow = MutableStateFlow(true)

        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = offlineFlow,
            autoFetchMetadataFlow = autoFetchFlow
        )

        assertFalse(policy.canAutoFetchRemoteMetadata())

        offlineFlow.value = false

        assertFalse(policy.isOfflineOnlyMode())
        assertTrue(policy.canAutoFetchRemoteMetadata())
        assertTrue(policy.canFetchRemoteMetadata(isUserInitiated = false))
        assertTrue(policy.canFetchRemoteMetadata(isUserInitiated = true))
    }
}
