// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinauts.client.core.pairing.LinkPayload
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.domain.DeviceSessionPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * What the pairing screen holds.
 *
 * The code that was read, the address it named, and what happened when the
 * phone tried to pair with it.
 */
data class PairingUiState(
    /** The address of the deployment the code named. */
    val baseUrl: String = "",
    /** The code itself. */
    val code: String = "",
    /** Whether the phone is pairing now. */
    val working: Boolean = false,
    /** Why it did not work, when it did not. */
    val failure: String? = null,
)

/**
 * Pairing the phone.
 *
 * **The QR is read, and the code is what is sent.** The code names the
 * deployment and the person to pair with; the phone asks that deployment to
 * pair it and keeps what comes back in the Android Keystore
 * (`docs/architecture/device-pairing.md`).
 */
class PairingViewModel(private val pairing: DeviceSessionPort) : ViewModel() {

    private val _state = MutableStateFlow(PairingUiState())
    val state: StateFlow<PairingUiState> = _state.asStateFlow()

    /**
     * That QR was read.
     *
     * **A QR that is not a pairing code is not one.** It is read, and it is
     * said so: a camera that read some other QR must not send its contents
     * to a server as though they were a code.
     */
    fun scanned(text: String) {
        val payload = LinkPayload.parse(text)
        if (payload == null) {
            _state.update { it.copy(failure = "that is not a Robinauts pairing code") }
            return
        }
        _state.update {
            it.copy(baseUrl = payload.baseUrl, code = payload.code, failure = null)
        }
        pair()
    }

    /** The code, written by hand. */
    fun setCode(code: String) {
        _state.update { it.copy(code = code) }
    }

    /** The address, written by hand. */
    fun setBaseUrl(baseUrl: String) {
        _state.update { it.copy(baseUrl = baseUrl) }
    }

    /** The phone pairs with that deployment. */
    fun pair() {
        val code = _state.value.code.trim()
        val baseUrl = _state.value.baseUrl.trim().trimEnd('/')
        if (code.isEmpty() || baseUrl.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(working = true, failure = null) }
            try {
                pairing.pair(baseUrl, code)
                _state.update { it.copy(working = false) }
            } catch (refused: ApiError) {
                _state.update { it.copy(working = false, failure = refused.detail) }
            } catch (_: IOException) {
                _state.update { it.copy(working = false, failure = "the request did not arrive") }
            } catch (_: Exception) {
                _state.update { it.copy(working = false, failure = "the pairing did not work") }
            }
        }
    }
}
