package com.whitewolf.ggsound

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StreamMode { RECEIVER, SENDER }
enum class SenderAudioSource { INTERNAL_AUDIO, MICROPHONE }

data class UiState(
    val isRunning: Boolean = false,
    val mode: StreamMode = StreamMode.RECEIVER,
    val statusText: String = "آماده به کار",
    val formatInfo: String = "",
    val vuLevel: Float = 0f
)

object StreamState {
    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    @Volatile
    var eqEnabled: Boolean = false
        private set

    val eqGains: FloatArray = floatArrayOf(0f, 0f, 0f, 0f, 0f)

    @Volatile
    var activeEqualizer: FiveBandEqualizer? = null

    fun update(transform: (UiState) -> UiState) {
        _uiState.value = transform(_uiState.value)
    }

    @JvmName("applyEqEnabled")
    fun setEqEnabled(enabled: Boolean) {
        eqEnabled = enabled
        activeEqualizer?.isEnabled = enabled
    }

    fun setEqBand(band: Int, gain: Float) {
        if (band in eqGains.indices) {
            eqGains[band] = gain
            activeEqualizer?.setBandGain(band, gain)
        }
    }

    fun setAllEqGains(gains: FloatArray) {
        for (i in eqGains.indices) {
            if (i < gains.size) eqGains[i] = gains[i]
        }
        activeEqualizer?.setAllGains(eqGains)
    }
}
