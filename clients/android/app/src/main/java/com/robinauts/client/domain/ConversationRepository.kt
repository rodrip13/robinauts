// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.domain

import com.robinauts.client.core.model.Agent
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.core.model.Message
import com.robinauts.client.core.wire.AguiEvent
import kotlinx.coroutines.flow.Flow

/**
 * The ports the interface talks to.
 *
 * The implementation lives in `data/` and the interface never names it: a
 * screen asks a repository for conversations, and a test hands it a double.
 * This is the same ports-and-adapters the backend is built on, with the same
 * name.
 */
interface ConversationRepository {
    /** Every conversation of the person, newest first as the API lists them. */
    suspend fun list(): List<ConversationSummary>

    /** That conversation, read: its messages and its running turn. */
    suspend fun open(id: String): OpenedConversation

    /** A new conversation, with the question that opens it. */
    suspend fun startTurn(agentId: String, text: String): Flow<TurnUpdate>

    /** A turn in a conversation that exists. */
    suspend fun continueTurn(conversationId: String, turn: TurnRequest): Flow<TurnUpdate>

    /** The stream of a turn that is already going, from a position. */
    suspend fun attach(conversationId: String, runId: String, after: Int): Flow<TurnUpdate>

    /** Asks that turn to stop. */
    suspend fun cancel(conversationId: String, runId: String)
}

/** The agents the deployment offers. */
interface AgentRepository {
    /** Every agent, as the API lists them. */
    suspend fun agents(): List<Agent>
}

/**
 * What a turn in a conversation that exists asks for.
 *
 * The four shapes of `docs/specs/wire.md`: a reply under a message, a new
 * version of a question, the answer to produce again, and the failed answer
 * to try again. The last two carry no text.
 */
sealed interface TurnRequest {
    /** A reply, under the message it answers. */
    data class Text(val text: String, val parentId: String) : TurnRequest

    /** A new version of a question. */
    data class Edit(val text: String, val editId: String) : TurnRequest

    /** An answer to produce again. */
    data class Regenerate(val answerId: String) : TurnRequest

    /** A failed answer to try again. */
    data class Retry(val failedAnswerId: String) : TurnRequest
}

/**
 * One event of a run, with the position to carry on after it, if it has one.
 *
 * The position is the platform's own numbering: the backend puts an id on
 * the **last** wire event derived from each of the run's events, so an event
 * without one is never something to re-attach after (`docs/specs/wire.md`).
 */
data class Numbered(
    val position: Int?,
    val event: AguiEvent,
)

/**
 * What a turn's stream produces: the run it is of, and then its events.
 *
 * **The run is said before any event.** The response's headers carry the
 * run's id and the conversation's, and they arrive before the first event
 * does — which is what lets a client that loses the connection know what to
 * re-attach to (`docs/specs/wire.md`).
 */
sealed interface TurnUpdate {
    /** The stream is of that run, of that conversation. */
    data class Started(val runId: String, val conversationId: String) : TurnUpdate

    /** One event of that run. */
    data class Event(val numbered: Numbered) : TurnUpdate
}

/**
 * What a read of a conversation found.
 *
 * The messages are the transcript the platform owns, and the running turn is
 * what the client may attach to: [resumeAfter] is the position to attach
 * after, and [resumeFollows] the message the turn's answer hangs under.
 */
data class OpenedConversation(
    val conversation: ConversationSummary,
    val messages: List<Message>,
    val runId: String?,
    val resumeAfter: Int,
    val resumeFollows: String?,
    /** The sentence to show about a run that ended badly, when one did. */
    val endedBadly: String?,
    /** The state that run ended in, when it ended badly. */
    val endedState: String?,
)
