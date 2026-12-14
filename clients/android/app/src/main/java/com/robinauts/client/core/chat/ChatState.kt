// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.chat

import com.robinauts.client.core.Failure
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.wire.AguiEvent

/**
 * What the chat holds, and the one function that changes it.
 *
 * A reducer, and nothing else: no network, no timers, no Compose. What
 * arrives — a conversation read from the API, an AG-UI event, a message
 * somebody typed — is an **action**, and what comes out is the **next
 * state**. That is what makes the interesting half of the chat a thing a test
 * can drive one event at a time, and it is where the rules of
 * `docs/specs/wire.md` about a stream that begins in the middle are written
 * down once.
 *
 * **The store is the truth and this is a view of it.** What is held here is
 * the conversation as it was last read, plus the message the run in flight is
 * producing — which is in no conversation until it is complete. When a turn
 * ends, the conversation is read again and what the server says replaces all
 * of it: real ids, the provenance of the answer. Nothing here is ever the
 * only copy of anything.
 *
 * **One thread, in order.** The server sends the one path a conversation
 * shows, and this holds it as a list. An edit or a regeneration cuts the list
 * after the edit point and goes on from there: what was after it is off the
 * screen for good, kept only in the store, and the next read says the same.
 *
 * **A tool call is part of the answer that made it, and its result is drawn
 * on the call.** The store holds the results of one batch as a tool message
 * under the answer; here that message is folded into the answer — it is no
 * bubble of its own — and the answer remembers its id, because it is what the
 * next message hangs under ([resultsId]). On the wire the call arrives as
 * AG-UI's tool events and the result as `TOOL_CALL_RESULT`; everything in
 * either is text the model or a tool wrote, held here as data for the
 * renderer to draw as text.
 */
data class ChatState(
    /** Which conversation this is of; nothing on an empty chat. */
    val conversationId: String? = null,
    /** Whether the conversation is being read. */
    val loading: Boolean = false,
    /** Why it could not be read. */
    val failure: Failure? = null,
    /** The thread, oldest first, and the message being produced at its end. */
    val messages: List<ChatMessage> = emptyList(),
    /** The run in flight. */
    val runId: String? = null,
    /**
     * A turn has been asked for and its run is not known yet.
     *
     * [runId] alone would leave the moment between the send and the
     * response's headers looking idle, which is the moment a person is most
     * likely to press send again.
     */
    val sending: Boolean = false,
    /** The assistant message the stream is writing, if one is open. */
    val writing: String? = null,
    /** The stretch of thinking that is open, if one is. */
    val thinking: String? = null,
    /** What to say about the last run when it did not end well. */
    val ended: String? = null,
    /**
     * Something said to the person, which only the person clears.
     *
     * Apart from [ended], which is about a run and goes when the next one
     * starts. A notice is about **what they just did** — a message that was
     * not sent, a stop that did not reach the server — and a run starting
     * milliseconds later must not wipe it.
     */
    val notice: String? = null,
    /**
     * The thread as it was before the turn on its way changed it.
     *
     * A turn the server refuses is one that never happened, so what it did to
     * the screen is undone: an edit that cut the thread and put a question at
     * its end, a regeneration or a retry that cut an answer off. The snapshot
     * is what was there, and it is put back as it was.
     */
    val before: List<ChatMessage>? = null,
)

/** How a message stands. */
enum class MessageState {
    /** The store's record of it. */
    Stored,

    /** The stream is writing it. */
    Running,

    /** It was stopped before it was finished. */
    Cancelled,

    /** Its turn failed. */
    Failed,
}

/** One piece of a message, of the three kinds the chat draws. */
sealed interface ChatPart {
    /**
     * A piece of what a message says, or of what it thought.
     *
     * [id] is the id of a stretch of thinking, which is how the event that
     * ends it finds it: a stretch has one because a turn may think more than
     * once and each one is a message of its own on the wire
     * (`api/agui.py`).
     */
    data class Text(val id: String? = null, val text: String, val reasoning: Boolean = false) : ChatPart

    /**
     * A call the answer made, and what came back.
     *
     * Everything in it is text the model or a tool wrote — the name the model
     * chose, the arguments it streamed, the tool's answer — and it is
     * rendered as data, never as markup (`docs/specs/wire.md`).
     */
    data class ToolCall(
        val id: String,
        val name: String,
        val argsText: String,
        /** The arguments as data: read from the store, or parsed once the call is whole. */
        val args: JsonObject? = null,
        /** What the tool answered, once it has. */
        val result: String? = null,
        /** Whether the tool said it failed. */
        val isError: Boolean = false,
    ) : ChatPart
}

/** One message, as the chat holds one. */
data class ChatMessage(
    val id: String,
    val role: String,
    val parts: List<ChatPart>,
    val state: MessageState,
    /** The sentence to show on a message whose run failed. */
    val detail: String? = null,
    /**
     * The tool message that answered this answer's calls, if one has.
     *
     * Not a message of the thread on the screen — its results are drawn on
     * the calls that made them — but one of the conversation's, and the one a
     * message after it hangs under. So it is what a new question or an edit
     * names as its parent, and where a cut after this answer is made.
     */
    val resultsId: String? = null,
)

/**
 * What that message says, as one piece of text.
 *
 * The text of the message, and nothing else: the calls it made and the
 * thinking it had are not what a question said, and an edit box is for the
 * question.
 */
fun ChatMessage.text(): String = parts
    .filterIsInstance<ChatPart.Text>()
    .filterNot { it.reasoning }
    .joinToString("") { it.text }

/** Everything that can change the chat. */
sealed interface ChatAction {
    /** An empty chat: nothing opened, nothing being read. */
    data object Cleared : ChatAction

    /** That conversation is being read. */
    data class Opening(val conversationId: String) : ChatAction

    /** It was read: this is what the server says it is. */
    data class Opened(
        val conversationId: String,
        val messages: List<com.robinauts.client.core.model.Message>,
        val runId: String?,
        /** How the last run ended, when it ended badly. */
        val endedBadly: String?,
        /** The state it ended in, when it ended badly. */
        val endedState: String? = null,
    ) : ChatAction

    /** It could not be read. */
    data class Unopened(val detail: String, val missing: Boolean) : ChatAction

    /**
     * Somebody sent a message: it is on the screen before the server has it.
     *
     * [after] is the message it goes after, and everything after **that** is
     * cut: nothing for a first message or an edit of one, the end of the
     * thread for a plain send, the message before the edited one for an edit.
     */
    data class Asked(val id: String, val after: String?, val text: String) : ChatAction

    /** An answer is to be produced again: it and everything after it are cut. */
    data class Again(val after: String?) : ChatAction

    /** The stream is open: this is the run it is of. */
    data class Started(val runId: String, val conversationId: String) : ChatAction

    /** One event of that run. */
    data class Event(val event: AguiEvent) : ChatAction

    /** The stream could not be picked up again: nothing is watching the run. */
    data class Lost(val detail: String) : ChatAction

    /** Something to say, and nothing else about the conversation changes. */
    data class Told(val detail: String) : ChatAction

    /**
     * The turn was refused before it began, so nothing about the run changed.
     *
     * Told apart from [Lost] because a conversation that is already answering
     * refuses a second turn (409) **while the first is still going**:
     * forgetting the run it is watching over a turn it never started would
     * leave the answer arriving into a thread that thinks nothing is
     * happening.
     */
    data class Refused(val detail: String) : ChatAction
}
