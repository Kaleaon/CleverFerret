@file:Suppress("MatchingDeclarationName")

package com.universalmedialibrary.ui.media.viewmodels

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.ui.media.screens.*
import com.universalmedialibrary.ui.media.theme.MediaColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Ambient Sounds ViewModel (Simplified)
 */
@HiltViewModel
class AmbientViewModel @Inject constructor() : ViewModel() {
    
    private val _uiState = MutableStateFlow(AmbientScreenState())
    val uiState: StateFlow<AmbientScreenState> = _uiState.asStateFlow()
    
    init {
        loadAmbientData()
    }
    
    private fun loadAmbientData() {
        val categories = listOf(
            AmbientCategory(
                id = "nature",
                name = "Nature",
                icon = Icons.Default.Nature,
                sounds = listOf(
                    AmbientSound("rain", "Rain", Icons.Default.WaterDrop, MediaColors.Info, ""),
                    AmbientSound("thunder", "Thunder", Icons.Default.Thunderstorm, MediaColors.Warning, ""),
                    AmbientSound("wind", "Wind", Icons.Default.Air, MediaColors.TextSecondary, "")
                )
            ),
            AmbientCategory(
                id = "water",
                name = "Water",
                icon = Icons.Default.Water,
                sounds = listOf(
                    AmbientSound("ocean", "Ocean Waves", Icons.Default.Waves, MediaColors.Info, ""),
                    AmbientSound("stream", "Stream", Icons.Default.Stream, MediaColors.Success, "")
                )
            )
        )
        
        val presets = listOf(
            AmbientPreset("focus", "Focus", Icons.Default.Psychology, MediaColors.AccentPrimary, emptyList()),
            AmbientPreset("sleep", "Sleep", Icons.Default.Bedtime, MediaColors.AccentSecondary, emptyList()),
            AmbientPreset("relax", "Relax", Icons.Default.Spa, MediaColors.Success, emptyList())
        )
        
        _uiState.update { it.copy(categories = categories, presets = presets) }
    }
    
    fun toggleSound(sound: AmbientSound) {
        viewModelScope.launch {
            val active = _uiState.value.activeSounds.toMutableList()
            if (active.any { it.id == sound.id }) {
                active.removeAll { it.id == sound.id }
            } else {
                active.add(sound)
            }
            _uiState.update { it.copy(activeSounds = active) }
        }
    }
    
    fun setVolume(sound: AmbientSound, volume: Float) {
        // Update volume
    }
    
    fun applyPreset(preset: AmbientPreset) {
        viewModelScope.launch {
            _uiState.update { it.copy(activePreset = preset) }
        }
    }
    
    fun savePreset(name: String) {
        viewModelScope.launch {
            // Save preset
        }
    }
}
