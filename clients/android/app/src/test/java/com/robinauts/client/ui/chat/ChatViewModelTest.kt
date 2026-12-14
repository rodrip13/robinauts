// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.chat

import com.robinauts.client.core.chat.ChatPart
import com.robinauts.client.core.model.Agent
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.core.model.Message
import com.robinauts.client.core.model.Part
import com.robinauts.client.core.wire.AguiEvent
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.domain.AgentRepository
import com.robinauts.client.domain.ConversationRepository
import com.robinauts.client.domain.Numbered
import com.robinauts.client.domain.OpenedConversation
import com.robinauts.client.domain.TurnRequest
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * The chat, driven by the reducer.
 *
 * The rules that matter to a person: a message that is sent asks for a turn,
 * a turn that is refused puts the thread back as it was, and the run is over
 * when the server says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a conversation is read when the chat opens`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?")))
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.chat.messages.size)
        assertEquals("Why", viewModel.state.value.title)
    }

    @Test
    fun `a message that is sent asks for a turn, and the answer is drawn`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(
            listOf(message("q", "user", "why?"), message("a", "assistant", "because")),
        )
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()

        repository.stream = flow {
            emit(TurnUpdate.Started("r", "c"))
            emit(TurnUpdate.Event(Numbered(null, AguiEvent.TextMessageStart("a2", "assistant"))))
            emit(TurnUpdate.Event(Numbered(null, AguiEvent.TextMessageContent("a2", "because not"))))
            emit(TurnUpdate.Event(Numbered(null, AguiEvent.RunFinished("r", false))))
            // The store is the truth: the conversation is read again.
            repository.opened = opened(
                listOf(
                    message("q", "user", "why?"),
                    message("a", "assistant", "because"),
                    message("a2", "assistant", "because not"),
                ),
            )
        }
        viewModel.setDraft("and why?")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(1, repository.turns.size)
        assertEquals(TurnRequest.Text("and why?", "a"), repository.turns[0])
        val answer = viewModel.state.value.chat.messages.last()
        assertEquals("because not", (answer.parts[0] as ChatPart.Text).text)
        assertEquals("", viewModel.state.value.draft)
    }

    @Test
    fun `a message after a question nobody answered is an edit of it`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?")))
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()

        repository.stream = flow { emit(TurnUpdate.Started("r", "c")) }
        viewModel.setDraft("why not")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(TurnRequest.Edit("why not", "q"), repository.turns[0])
    }

    @Test
    fun `a turn that was refused puts the thread back as it was`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?")))
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()

        repository.stream = flow {
            throw ApiError(409, "one_at_a_time", "the conversation is answering")
        }
        viewModel.setDraft("and why?")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.chat.messages.size)
        assertEquals("the conversation is answering", viewModel.state.value.chat.ended)
    }

    @Test
    fun `a conversation that is answering refuses another turn`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?"))).copy(runId = "r")
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()

        viewModel.setDraft("and why?")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(0, repository.turns.size)
        assertEquals(Notice.OneAtATime, viewModel.state.value.notice)
    }

    @Test
    fun `the conversation is read again when the run ends`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?")))
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()
        assertEquals(1, repository.reads)

        repository.stream = flow {
            emit(TurnUpdate.Started("r", "c"))
            emit(TurnUpdate.Event(Numbered(null, AguiEvent.RunFinished("r", false))))
        }
        viewModel.setDraft("and why?")
        viewModel.send()
        advanceUntilIdle()

        assertEquals(2, repository.reads)
    }

    @Test
    fun `a run that is already going is watched when the chat opens`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?"))).copy(
            runId = "r",
            resumeAfter = 4,
        )
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()
        assertEquals(1, repository.attached.size)
        assertEquals(Triple("c", "r", 4), repository.attached[0])
    }

    @Test
    fun `a stop that does not arrive is said`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.opened = opened(listOf(message("q", "user", "why?"))).copy(runId = "r")
        repository.refusesCancel = true
        val viewModel = ChatViewModel(repository, repository, "c")
        advanceUntilIdle()
        viewModel.cancel()
        advanceUntilIdle()
        assertEquals(Notice.StopDidNotArrive, viewModel.state.value.notice)
    }

    @Test
    fun `an answer that is produced again is a regeneration, and a failed one a retry`() =
        runTest(dispatcher) {
            val repository = FakeRepository()
            repository.opened = opened(
                listOf(message("q", "user", "why?"), message("a", "assistant", "because")),
            )
            val viewModel = ChatViewModel(repository, repository, "c")
            advanceUntilIdle()

            viewModel.regenerate("a")
            advanceUntilIdle()
            assertEquals(TurnRequest.Regenerate("a"), repository.turns[0])

            repository.opened = opened(
                listOf(
                    message("q", "user", "why?"),
                    message("a", "assistant", "because", failed = true),
                ),
            )
            viewModel.refresh()
            advanceUntilIdle()
            viewModel.regenerate("a")
            advanceUntilIdle()
            assertEquals(TurnRequest.Retry("a"), repository.turns[1])
        }

    @Test
    fun `a conversation that does not exist yet asks the agents who they are`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.agents = listOf(Agent("ada", "Ada", "claude", "sonnet", listOf("sonnet")))
        val viewModel = ChatViewModel(repository, repository, null)
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.agents.size)
        assertEquals("ada", viewModel.state.value.agentId)
        assertNull(viewModel.state.value.conversationId)
    }

    @Test
    fun `a conversation that did not exist now does, and the screen is told`() = runTest(dispatcher) {
        val repository = FakeRepository()
        repository.agents = listOf(Agent("ada", "Ada", "claude", "sonnet", listOf("sonnet")))
        val viewModel = ChatViewModel(repository, repository, null)
        advanceUntilIdle()

        repository.stream = flow {
            emit(TurnUpdate.Started("r", "new"))
        }
        viewModel.setDraft("why?")
        viewModel.send()
        advanceUntilIdle()

        assertNotNull(viewModel.events)
    }

    /** A repository that answers what the test says. */
    private class FakeRepository : ConversationRepository, AgentRepository {

        /** The conversation a read answers with. */
        var opened: OpenedConversation = OpenedConversation(
            conversation = ConversationSummary("c", "Why", "ada", "sonnet", "p", "", "", false),
            messages = emptyList(),
            runId = null,
            resumeAfter = 0,
            resumeFollows = null,
            endedBadly = null,
            endedState = null,
        )

        /** The agents a read answers with. */
        var agents: List<Agent> = emptyList()

        /** The stream of the next turn. */
        var stream: Flow<TurnUpdate> = emptyFlow()

        /** The turns that were asked for. */
        val turns = mutableListOf<TurnRequest>()

        /** The runs that were watched again. */
        val attached = mutableListOf<Triple<String, String, Int>>()

        /** How many times the conversation was read. */
        var reads = 0

        /** Whether the stop is refused. */
        var refusesCancel = false

        override suspend fun list(): List<ConversationSummary> = emptyList()

        override suspend fun open(id: String): OpenedConversation {
            reads += 1
            return opened
        }

        override suspend fun startTurn(agentId: String, text: String): Flow<TurnUpdate> = stream

        override suspend fun continueTurn(
            conversationId: String,
            turn: TurnRequest,
        ): Flow<TurnUpdate> {
            turns += turn
            return stream
        }

        override suspend fun attach(
            conversationId: String,
            runId: String,
            after: Int,
        ): Flow<TurnUpdate> {
            attached += Triple(conversationId, runId, after)
            return stream
        }

        override suspend fun cancel(conversationId: String, runId: String) {
            if (refusesCancel) throw ApiError(500, "internal", "it did not arrive")
        }

        override suspend fun agents(): List<Agent> = agents
    }

    /** A conversation as the API answers with it. */
    private fun opened(messages: List<Message>): OpenedConversation = OpenedConversation(
        conversation = ConversationSummary("c", "Why", "ada", "sonnet", "p", "", "", false),
        messages = messages,
        runId = null,
        resumeAfter = 0,
        resumeFollows = null,
        endedBadly = null,
        endedState = null,
    )

    /** A message of the API's. */
    private fun message(
        id: String,
        role: String,
        text: String,
        failed: Boolean = false,
    ): Message = Message(
        id = id,
        role = role,
        createdAt = "",
        failed = failed,
        parts = listOf(Part.Text(text)),
        provenance = null,
    )
}
