// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.model

import com.robinauts.client.core.json.JsonArray
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.json.JsonValue

/**
 * What the API says a conversation is.
 *
 * The client does not write the transcript's format — the platform owns it
 * (`docs/architecture/data-model.md`) — so this is a reading of what the API
 * sends and nothing more. A field nobody here knows is ignored, and a field
 * this build needs that the API does not send leaves the piece out of the
 * reading rather than the reading out of the piece.
 */
data class ConversationSummary(
    val id: String,
    val title: String,
    val agent: String,
    val model: String,
    val projectId: String,
    val createdAt: String,
    val updatedAt: String,
    /** Whether a turn is going in it, as the listing says. */
    val running: Boolean,
) {
    companion object {
        /** That conversation, or nothing when the body does not hold one. */
        fun from(json: JsonObject): ConversationSummary? {
            val id = json.optString("id") ?: return null
            return ConversationSummary(
                id = id,
                title = json.optString("title") ?: "",
                agent = json.optString("agent") ?: "",
                model = json.optString("model") ?: "",
                projectId = json.optString("project_id") ?: "",
                createdAt = json.optString("created_at") ?: "",
                updatedAt = json.optString("updated_at") ?: "",
                running = json.optBool("running") ?: false,
            )
        }
    }
}

/**
 * One message of a conversation, as the API sends it.
 *
 * The parts are in the order they were streamed, and the transcript is the
 * platform's own format; this is a reading of it, not a writing of it.
 */
data class Message(
    val id: String,
    val role: String,
    val createdAt: String,
    /** Whether the turn that produced it failed. */
    val failed: Boolean,
    val parts: List<Part>,
    val provenance: Provenance?,
) {
    companion object {
        /** That message, or nothing when the body does not hold one. */
        fun from(json: JsonObject): Message? {
            val id = json.optString("id") ?: return null
            return Message(
                id = id,
                role = json.optString("role") ?: "assistant",
                createdAt = json.optString("created_at") ?: "",
                failed = json.optBool("failed") ?: false,
                parts = json.optArray("parts")?.items.orEmpty().mapNotNull { part ->
                    (part as? JsonObject)?.let { Part.from(it) }
                },
                provenance = json.optObject("provenance")?.let { Provenance.from(it) },
            )
        }
    }
}

/** What an answer was produced by. */
data class Provenance(
    val agent: String,
    val engine: String,
    val model: String,
    val runId: String,
) {
    companion object {
        /** That provenance, or nothing when the body does not hold one. */
        fun from(json: JsonObject): Provenance? {
            val runId = json.optString("run_id") ?: return null
            return Provenance(
                agent = json.optString("agent") ?: "",
                engine = json.optString("engine") ?: "",
                model = json.optString("model") ?: "",
                runId = runId,
            )
        }
    }
}

/**
 * One piece of a message.
 *
 * The three kinds the platform writes: what was said, what was thought, and
 * what a tool was called with and answered.
 */
sealed interface Part {
    /** What the message says. */
    data class Text(val text: String) : Part

    /** A call a model made. */
    data class ToolCall(
        val callId: String,
        val name: String,
        /** The arguments, as data: the model filled the tool's input schema. */
        val arguments: JsonObject,
    ) : Part

    /** What a tool answered. */
    data class ToolResult(
        val callId: String,
        val text: String,
        val isError: Boolean,
    ) : Part

    companion object {
        /** That part, or nothing when the body holds no part this build knows. */
        fun from(json: JsonObject): Part? = when (json.optString("kind")) {
            "text" -> json.optString("text")?.let { Text(it) }
            "tool_call" -> {
                val callId = json.optString("call_id") ?: return null
                val name = json.optString("name") ?: return null
                ToolCall(callId, name, json.optObject("arguments") ?: JsonObject(emptyMap()))
            }
            "tool_result" -> {
                val callId = json.optString("call_id") ?: return null
                ToolResult(callId, json.optString("text") ?: "", json.optBool("is_error") ?: false)
            }
            else -> null
        }
    }
}

/** An agent the deployment offers, and the models it may run on. */
data class Agent(
    val id: String,
    val title: String,
    val engine: String,
    /** The agent's default model. */
    val model: String,
    /** Every model it lists, the first of which is the default. */
    val models: List<String>,
) {
    companion object {
        /** That agent, or nothing when the body does not hold one. */
        fun from(json: JsonObject): Agent? {
            val id = json.optString("id") ?: return null
            return Agent(
                id = id,
                title = json.optString("title") ?: "",
                engine = json.optString("engine") ?: "",
                model = json.optString("model") ?: "",
                models = json.optArray("models")?.items.orEmpty().mapNotNull { item ->
                    (item as? com.robinauts.client.core.json.JsonString)?.value
                },
            )
        }
    }
}

/** The items of a listing that the API answers with a list and a cursor. */
fun JsonObject.items(): List<JsonValue> = optArray("items")?.items.orEmpty()
