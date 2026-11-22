// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.api

import com.robinauts.client.core.chat.ENDED_BADLY
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.model.Agent
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.core.model.Message
import com.robinauts.client.data.http.HttpPort
import com.robinauts.client.domain.OpenedConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The plain JSON part of the wire.
 *
 * Every route the client reads that is not a stream (`docs/specs/wire.md`).
 * The streaming ones are in `../stream/`.
 */
class RobinautsApi(private val http: HttpPort) {

    /** The agents the deployment offers. */
    suspend fun agents(): List<Agent> = withContext(Dispatchers.IO) {
        val body = readObject(http.get("/robinauts/api/agents").body)
        body.optArray("items")?.items.orEmpty().mapNotNull { item ->
            (item as? JsonObject)?.let { Agent.from(it) }
        }
    }

    /** Every conversation of the person. */
    suspend fun conversations(): List<ConversationSummary> = withContext(Dispatchers.IO) {
        val body = readObject(http.get("/robinauts/api/conversations").body)
        body.optArray("items")?.items.orEmpty().mapNotNull { item ->
            (item as? JsonObject)?.let { ConversationSummary.from(it) }
        }
    }

    /**
     * That conversation, read.
     *
     * The messages are the transcript the platform owns, and the run, when
     * one is going, is where the client may attach: `resume.after` is the
     * position to attach after, and `resume.follows` the message the turn's
     * answer hangs under (`docs/specs/wire.md`).
     */
    suspend fun conversation(id: String): OpenedConversation = withContext(Dispatchers.IO) {
        val body = readObject(http.get("/robinauts/api/conversations/$id").body)
        val conversation = body.optObject("conversation")?.let { ConversationSummary.from(it) }
            ?: ConversationSummary(
                id = id,
                title = "",
                agent = "",
                model = "",
                projectId = "",
                createdAt = "",
                updatedAt = "",
                running = false,
            )
        val resume = body.optObject("resume")
        val ended = body.optObject("ended_badly")
        OpenedConversation(
            conversation = conversation,
            messages = body.optArray("messages")?.items.orEmpty().mapNotNull { item ->
                (item as? JsonObject)?.let { Message.from(it) }
            },
            runId = body.optString("run_id"),
            resumeAfter = resume?.optInt("after") ?: 0,
            resumeFollows = resume?.optString("follows"),
            endedBadly = ended?.let { ENDED_BADLY[it.optString("state")] },
            endedState = ended?.optString("state"),
        )
    }

    /** Asks that turn to stop. */
    suspend fun cancel(conversationId: String, runId: String) = withContext(Dispatchers.IO) {
        http.post(
            "/robinauts/api/conversations/$conversationId/runs/$runId/cancel",
            JsonObject(emptyMap()),
        )
    }
}
