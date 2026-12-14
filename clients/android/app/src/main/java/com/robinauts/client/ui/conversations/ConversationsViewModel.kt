// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.conversations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinauts.client.core.Failure
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.domain.ChangeFeedPort
import com.robinauts.client.domain.ConversationRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * What the list of conversations holds.
 *
 * The conversations as the API lists them, and why they are not there when
 * they are not.
 */
data class ConversationsUiState(
    /** Whether the list is being read. */
    val loading: Boolean = false,
    /** The conversations, newest first as the API lists them. */
    val conversations: List<ConversationSummary> = emptyList(),
    /** Why the list could not be read. */
    val failure: Failure? = null,
)

/**
 * The list of conversations.
 *
 * **The feed is what keeps it true.** A page left open follows what other
 * clients do through the change feed, and every version that grows is a
 * reason to read the list again (`docs/specs/wire.md`). The feed only
 * signals: what changed is read again, not told.
 */
class ConversationsViewModel(
    private val repository: ConversationRepository,
    private val changes: ChangeFeedPort,
) : ViewModel() {

    private val _state = MutableStateFlow(ConversationsUiState())
    val state: StateFlow<ConversationsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            refresh()
            follow()
        }
    }

    /** The list, read again. */
    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                val conversations = repository.list()
                _state.update {
                    it.copy(loading = false, conversations = conversations, failure = null)
                }
            } catch (refused: ApiError) {
                _state.update {
                    it.copy(
                        loading = false,
                        failure = Failure.Refused(
                            status = refused.status,
                            code = refused.code,
                            detail = refused.detail,
                        ),
                    )
                }
            } catch (_: IOException) {
                _state.update {
                    it.copy(
                        loading = false,
                        failure = Failure.Network("the list could not be read"),
                    )
                }
            }
        }
    }

    /**
     * The feed, followed.
     *
     * **One request, held open.** The route answers when the version differs
     * from the one it was given, or with the unchanged version once the
     * timeout is up — which is the client's own wait, not a failure: it asks
     * again.
     */
    private suspend fun follow() {
        var version = 0
        while (currentCoroutineContext().isActive) {
            val next = try {
                changes.await(version, TIMEOUT_SECONDS)
            } catch (_: Exception) {
                // The feed could not be reached. The list is still what it
                // was, and the phone is still waiting for the next version.
                delay(RETRY_MILLIS)
                continue
            }
            if (next != version) {
                version = next
                refresh()
            }
        }
    }

    private companion object {
        /** How long the feed holds the answer while nothing has changed. */
        const val TIMEOUT_SECONDS = 25

        /** How long to wait before asking again after a failure. */
        const val RETRY_MILLIS = 2_000L
    }
}
