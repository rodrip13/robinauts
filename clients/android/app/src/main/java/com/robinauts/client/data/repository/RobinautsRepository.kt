// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.repository

import com.robinauts.client.core.model.Agent
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.data.api.RobinautsApi
import com.robinauts.client.data.stream.TurnStream
import com.robinauts.client.domain.AgentRepository
import com.robinauts.client.domain.ConversationRepository
import com.robinauts.client.domain.OpenedConversation
import com.robinauts.client.domain.TurnRequest
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.flow.Flow

/**
 * The conversations, over the wire.
 *
 * **The platform owns the conversation.** This reads it, sends turns at it
 * and watches the answers — and it never keeps a conversation of its own:
 * after a turn ends the conversation is read again, and what the server says
 * replaces what was on the screen (`docs/specs/wire.md`).
 */
class RobinautsRepository(
    private val api: RobinautsApi,
    private val stream: TurnStream,
) : ConversationRepository, AgentRepository {

    override suspend fun list(): List<ConversationSummary> = api.conversations()

    override suspend fun open(id: String): OpenedConversation = api.conversation(id)

    override suspend fun startTurn(agentId: String, text: String): Flow<TurnUpdate> =
        stream.start(agentId, text)

    override suspend fun continueTurn(
        conversationId: String,
        turn: TurnRequest,
    ): Flow<TurnUpdate> = stream.continueTurn(conversationId, turn)

    override suspend fun attach(
        conversationId: String,
        runId: String,
        after: Int,
    ): Flow<TurnUpdate> = stream.attach(conversationId, runId, after)

    override suspend fun cancel(conversationId: String, runId: String) {
        api.cancel(conversationId, runId)
    }

    override suspend fun agents(): List<Agent> = api.agents()
}
