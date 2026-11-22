// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinauts.client.core.chat.AskedIn
import com.robinauts.client.core.chat.ChatAction
import com.robinauts.client.core.chat.ChatState
import com.robinauts.client.core.chat.MessageState
import com.robinauts.client.core.chat.askedIn
import com.robinauts.client.core.chat.isUnsent
import com.robinauts.client.core.chat.parentOf
import com.robinauts.client.core.chat.reduce
import com.robinauts.client.core.chat.storedParent
import com.robinauts.client.core.chat.turnStart
import com.robinauts.client.core.chat.under
import com.robinauts.client.core.chat.UNSENT
import com.robinauts.client.core.model.Agent
import com.robinauts.client.core.sse.SseOverflowException
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.data.stream.StreamLostException
import com.robinauts.client.domain.AgentRepository
import com.robinauts.client.domain.ConversationRepository
import com.robinauts.client.domain.OpenedConversation
import com.robinauts.client.domain.TurnRequest
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/**
 * What the person is told, and nothing else.
 *
 * **The words are the interface's, not the core's.** The core keeps the
 * sentences the backend writes — the reason a turn was refused, the reason a
 * run ended badly — and those are said as they are. These are the sentences
 * this client writes about itself, and they are named here so that the
 * interface can say them in the language the phone is in.
 */
enum class Notice {
    /** A turn was asked for while one was still answering. */
    OneAtATime,

    /** The stop did not reach the server; the answer is still coming. */
    StopDidNotArrive,

    /** The message was not sent. */
    NotSent,
}

/**
 * What the chat screen holds.
 *
 * The chat itself is the core's [ChatState] — the reducer's, which knows the
 * rules of a stream that begins in the middle — and what is around it is
 * the screen's own: what is being typed, what is being edited, and which
 * agent a conversation that does not exist yet is about.
 */
data class ChatUiState(
    /** Which conversation this is; nothing while a new one is being made. */
    val conversationId: String? = null,
    /** What the conversation is called, as the API says it. */
    val title: String = "",
    /** The chat, as the reducer holds it. */
    val chat: ChatState = ChatState(),
    /** What the composer says. */
    val draft: String = "",
    /** The question being edited, and what its box says. */
    val editingId: String? = null,
    val editingText: String = "",
    /** The agents the deployment offers, for a conversation that is not yet. */
    val agents: List<Agent> = emptyList(),
    /** The agent a new conversation is about. */
    val agentId: String? = null,
    /** What to say to the person. */
    val notice: Notice? = null,
)

/** What the screen has to do for itself. */
sealed interface ChatEvent {
    /** A conversation that did not exist now does; the screen goes to it. */
    data class Opened(val conversationId: String) : ChatEvent
}

/**
 * The chat, driven by the reducer.
 *
 * **Unidirectional, and the reducer is the only one that changes the chat.**
 * What the person does is an action; what the wire sends is an action; what
 * comes out is the next state. Nothing here reaches into the state to
 * change it, and nothing here draws.
 *
 * **The platform owns the conversation.** After a turn ends the conversation
 * is read again, and what the server says replaces what was on the screen
 * (`docs/specs/wire.md`): the ids are the server's, the answer carries its
 * provenance, and the thread is the one the server shows.
 */
class ChatViewModel(
    private val repository: ConversationRepository,
    private val agentRepository: AgentRepository,
    private val conversationId: String?,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState(conversationId = conversationId))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    /** The turn being watched, if one is. */
    private var turn: Job? = null

    /** What a message the server has not heard about is called. */
    private var counter = 0

    init {
        viewModelScope.launch {
            if (conversationId == null) loadAgents() else open()
        }
    }

    // -- the person's side ------------------------------------------------

    /** What the composer says. */
    fun setDraft(text: String) {
        _state.update { it.copy(draft = text) }
    }

    /** The edit box is open on that question, saying this. */
    fun beginEdit(messageId: String, text: String) {
        _state.update { it.copy(editingId = messageId, editingText = text) }
    }

    /** What the edit box says. */
    fun setEditText(text: String) {
        _state.update { it.copy(editingText = text) }
    }

    /** The edit box is closed without sending. */
    fun cancelEdit() {
        _state.update { it.copy(editingId = null, editingText = "") }
    }

    /** A new question: what the composer sends. */
    fun send() {
        val text = _state.value.draft.trim()
        if (text.isEmpty()) return
        val chat = _state.value.chat
        if (busy()) {
            _state.update { it.copy(notice = Notice.OneAtATime) }
            return
        }
        val conversation = chat.conversationId
        if (conversation != null) {
            // **What the thread asks for.** A new message under the end of
            // the thread, or a new version of the question that is there.
            val asked = askedIn(chat, text) ?: return
            dispatch(ChatAction.Asked(unsent(), under(chat), text))
            _state.update { it.copy(draft = "") }
            val request = when (asked) {
                is AskedIn.Reply -> TurnRequest.Text(text, asked.parentId)
                is AskedIn.Edit -> TurnRequest.Edit(text, asked.edit)
            }
            follow { repository.continueTurn(conversation, request) }
            return
        }
        val agent = _state.value.agentId ?: return
        dispatch(ChatAction.Asked(unsent(), null, text))
        _state.update { it.copy(draft = "") }
        follow { repository.startTurn(agent, text) }
    }

    /** The edit box sent: that question replaced by a new one. */
    fun submitEdit() {
        val text = _state.value.editingText.trim()
        val conversation = _state.value.chat.conversationId ?: return
        val edited = _state.value.editingId ?: return
        if (text.isEmpty()) return
        if (busy()) {
            _state.update { it.copy(notice = Notice.OneAtATime) }
            return
        }
        // **A question the server has never been told about is not one to
        // edit**: the backend would answer 404 for it.
        if (isUnsent(edited)) return
        val chat = _state.value.chat
        val parent = parentOf(chat.messages, edited)
        dispatch(ChatAction.Asked(unsent(), storedParent(chat, parent), text))
        _state.update { it.copy(editingId = null, editingText = "") }
        follow { repository.continueTurn(conversation, TurnRequest.Edit(text, edited)) }
    }

    /** That answer produced again: what Refresh does. */
    fun regenerate(answerId: String) {
        val conversation = _state.value.chat.conversationId ?: return
        if (busy()) {
            _state.update { it.copy(notice = Notice.OneAtATime) }
            return
        }
        val chat = _state.value.chat
        // **The same button is Retry on an answer that failed.** A
        // regeneration drops the answer from what the model sees; a retry
        // keeps the failure for it to see.
        val failed = chat.messages.any { it.id == answerId && it.state == MessageState.Failed }
        // Neither carries a new message, and both take the answer off the
        // screen: the cut is at the question of the turn it is part of.
        val after = turnStart(chat, answerId) ?: parentOf(chat.messages, answerId)
        dispatch(ChatAction.Again(after))
        val request = if (failed) {
            TurnRequest.Retry(answerId)
        } else {
            TurnRequest.Regenerate(answerId)
        }
        follow { repository.continueTurn(conversation, request) }
    }

    /** The run in flight stops: what the stop button does. */
    fun cancel() {
        val chat = _state.value.chat
        val conversation = chat.conversationId ?: return
        val run = chat.runId ?: return
        viewModelScope.launch {
            try {
                repository.cancel(conversation, run)
            } catch (_: Exception) {
                // **Nothing about the run changed**, and the stream watching
                // it is still watching: the request failed, so nothing was
                // cancelled and the answer carries on arriving.
                _state.update { it.copy(notice = Notice.StopDidNotArrive) }
            }
        }
    }

    /** The conversation is read again: what a pull to refresh does. */
    fun refresh() {
        viewModelScope.launch { read() }
    }

    /** The agent a conversation that does not exist yet is about. */
    fun chooseAgent(agentId: String) {
        _state.update { it.copy(agentId = agentId) }
    }

    // -- the wire's side --------------------------------------------------

    /** The conversation is read, and a run that is going is watched. */
    private suspend fun open() {
        val opened = read() ?: return
        val run = opened.runId ?: return
        turn = viewModelScope.launch {
            watch { repository.attach(opened.conversation.id, run, opened.resumeAfter) }
        }
    }

    /** That conversation, read; nothing when it could not be read. */
    private suspend fun read(): OpenedConversation? {
        val id = _state.value.conversationId ?: return null
        dispatch(ChatAction.Opening(id))
        return try {
            val opened = repository.open(id)
            _state.update { it.copy(title = opened.conversation.title) }
            dispatch(
                ChatAction.Opened(
                    conversationId = id,
                    messages = opened.messages,
                    runId = opened.runId,
                    endedBadly = opened.endedBadly,
                    endedState = opened.endedState,
                ),
            )
            opened
        } catch (refused: ApiError) {
            dispatch(ChatAction.Unopened(refused.detail, refused.status == 404))
            null
        } catch (_: IOException) {
            dispatch(ChatAction.Unopened("the request did not arrive", false))
            null
        }
    }

    /**
     * A turn is asked for and its stream is watched.
     *
     * The stream says the run before any event does, and the events are
     * what the reducer is given, one at a time.
     */
    private fun follow(start: suspend () -> Flow<TurnUpdate>) {
        turn?.cancel()
        turn = viewModelScope.launch { watch(start) }
    }

    /** That stream, read to its end. */
    private suspend fun watch(start: suspend () -> Flow<TurnUpdate>) {
        try {
            start().collect { update ->
                when (update) {
                    is TurnUpdate.Started -> {
                        // **The run is said before any event of it.** A
                        // stream this client is only watching says the run
                        // it knows already, and saying it again would take
                        // the reason a run ended badly off the screen.
                        if (_state.value.chat.runId != update.runId) {
                            dispatch(ChatAction.Started(update.runId, update.conversationId))
                        }
                        if (_state.value.conversationId == null) {
                            _events.trySend(ChatEvent.Opened(update.conversationId))
                        }
                    }
                    is TurnUpdate.Event -> dispatch(ChatAction.Event(update.numbered.event))
                }
            }
            // The run is over: **the store is the truth**, so the
            // conversation is read again and what the server says replaces
            // what was on the screen.
            read()
        } catch (refused: ApiError) {
            // **A refusal is an answer.** The turn never began, so what it
            // did to the screen is undone as one.
            dispatch(ChatAction.Refused(refused.detail))
        } catch (_: SseOverflowException) {
            dispatch(ChatAction.Lost("the answer was too long to read in one piece"))
        } catch (_: StreamLostException) {
            lost()
        } catch (_: IOException) {
            lost()
        }
    }

    /**
     * The connection went and the run did not.
     *
     * **Once.** The conversation is read again: a run that is still in
     * flight there is one to watch again, and a run that is not is a thing
     * to say rather than to keep watching for.
     */
    private suspend fun lost() {
        val opened = read()
        val run = opened?.runId
        val id = opened?.conversation?.id
        if (run == null || id == null) {
            dispatch(ChatAction.Lost("the connection to this answer was lost"))
            return
        }
        turn = viewModelScope.launch {
            watch { repository.attach(id, run, opened.resumeAfter) }
        }
    }

    /** The agents the deployment offers. */
    private suspend fun loadAgents() {
        try {
            val agents = agentRepository.agents()
            _state.update { it.copy(agents = agents, agentId = it.agentId ?: agents.firstOrNull()?.id) }
        } catch (_: Exception) {
            _state.update { it.copy(agents = emptyList()) }
        }
    }

    /** One action, and the next state. */
    private fun dispatch(action: ChatAction) {
        _state.update { it.copy(chat = reduce(it.chat, action)) }
    }

    /** Whether a turn is already going. */
    private fun busy(): Boolean {
        val chat = _state.value.chat
        return chat.runId != null || chat.sending
    }

    /** An id for a message the server has not been told about yet. */
    private fun unsent(): String {
        counter += 1
        return "$UNSENT$counter-${UUID.randomUUID()}"
    }
}
