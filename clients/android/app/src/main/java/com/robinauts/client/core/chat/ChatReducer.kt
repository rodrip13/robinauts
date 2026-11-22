// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.chat

import com.robinauts.client.core.Failure
import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonException
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.model.Message
import com.robinauts.client.core.model.Part
import com.robinauts.client.core.wire.AguiEvent

/**
 * How a run that ended badly is said, one fixed sentence per state.
 *
 * The states are the API's closed set today, and a build that met one it did
 * not know must say that something went wrong rather than render whatever a
 * map inherited under that name.
 */
val ENDED_BADLY: Map<String, String> = mapOf(
    "cancelled" to "This answer was stopped before it was finished.",
    "failed" to "This answer did not finish: something went wrong while it was being produced.",
    "interrupted" to
        "This answer was interrupted when the server stopped. Sending the message again is how it is retried.",
)

/**
 * The same, for the `code` of an AG-UI `RUN_ERROR` (`docs/specs/wire.md`).
 *
 * The event carries a sentence of the backend's as well, and this is used
 * instead of it: what the backend sends is written for a reader of a stock
 * AG-UI client, and the two states it shares with [ENDED_BADLY] should read
 * the same here whether they arrived in a stream or in a reload.
 */
val RUN_ERRORS: Map<String, String> = mapOf(
    "failed" to ENDED_BADLY.getValue("failed"),
    "interrupted" to ENDED_BADLY.getValue("interrupted"),
    "quiet" to
        "This answer stopped saying anything and was given up on. Sending the message again is how it is retried.",
    "gone" to "This answer is no longer there. Open the conversation again to see what it is.",
    "internal" to "Something went wrong while this answer was being produced.",
)

private const val ENDED_SOMEHOW = "This answer did not finish."

/** That code's sentence, and one for a code this build does not know. */
fun saidFor(code: String): String = RUN_ERRORS[code] ?: ENDED_SOMEHOW

/**
 * The one function that changes the chat.
 *
 * A port of `frontend/src/chat/state.ts`, translated rather than copied: the
 * behaviour is the one the frontend's tests hold, and the shape is Kotlin's.
 */
fun reduce(state: ChatState, action: ChatAction): ChatState = when (action) {
    is ChatAction.Cleared ->
        // A different conversation is a different page, not this one with
        // other messages: what is on the screen goes.
        ChatState()

    is ChatAction.Opening ->
        // Reading the same one again -- which is what follows a turn -- keeps
        // what is there until the answer arrives.
        if (state.conversationId == action.conversationId) {
            state.copy(loading = true)
        } else {
            ChatState(conversationId = action.conversationId, loading = true)
        }

    is ChatAction.Opened -> {
        // **A message the store still says the same thing about is the message
        // this state already holds.** Identity is what the thread draws by,
        // so rebuilding every object on the read that ends a turn would
        // redraw a whole conversation over one answer.
        val before = state.messages.associateBy { it.id }
        val messages = folded(
            action.messages,
            action.runId,
            action.endedState,
            action.endedBadly,
        ).map { fresh ->
            val already = before[fresh.id]
            if (already != null && unchanged(already, fresh)) already else fresh
        }
        state.copy(
            conversationId = action.conversationId,
            loading = false,
            failure = null,
            messages = messages,
            runId = action.runId,
            sending = false,
            writing = null,
            thinking = null,
            // Said once: by the failed answer when there is one at the end.
            ended = if (messages.lastOrNull()?.state == MessageState.Failed) null else action.endedBadly,
            before = null,
        )
    }

    is ChatAction.Unopened ->
        // Nothing is being watched either: a conversation that could not be
        // read is one whose run, if it had one, this client is not following.
        // Leaving `runId` set would be a thread that says it is answering
        // behind a page that says it could not be opened.
        state.copy(
            loading = false,
            runId = null,
            sending = false,
            writing = null,
            thinking = null,
            failure = Failure.Refused(
                status = if (action.missing) 404 else 0,
                code = if (action.missing) "not_found" else "unreadable",
                detail = action.detail,
            ),
        )

    is ChatAction.Asked -> {
        val asked = ChatMessage(
            id = action.id,
            role = "user",
            parts = listOf(ChatPart.Text(text = action.text)),
            state = MessageState.Stored,
        )
        state.copy(
            messages = upTo(state, action.after) + asked,
            before = state.messages,
            sending = true,
            ended = null,
            // The person has asked for something that went out, so whatever
            // they were last told about a turn that did not is behind them.
            notice = null,
        )
    }

    is ChatAction.Again ->
        // Nothing is added: a regeneration answers the question the turn
        // already had. The old answer comes off the screen, and the new one
        // arrives where it stood.
        state.copy(
            messages = upTo(state, action.after),
            before = state.messages,
            sending = true,
            ended = null,
            notice = null,
        )

    is ChatAction.Started -> state.copy(
        conversationId = action.conversationId,
        runId = action.runId,
        sending = false,
        before = null,
        ended = null,
    )

    is ChatAction.Told -> state.copy(notice = action.detail)

    is ChatAction.Event -> applied(state, action.event)

    is ChatAction.Lost ->
        // Nothing is watching the run, so nothing will say that the message it
        // was writing is over: it is closed here, or it spins for ever.
        // `cancelled` and not `failed`, because nothing is known to have gone
        // wrong with the answer -- only with the watching of it.
        ending(state, MessageState.Cancelled).copy(ended = action.detail)

    is ChatAction.Refused ->
        // The thread goes back to what it was: the server refused the turn
        // that would have changed the conversation, so what that turn did to
        // the screen is undone as one.
        state.copy(
            messages = state.before ?: state.messages,
            before = null,
            sending = false,
            ended = action.detail,
        )
}

/**
 * The thread up to and including `after`; nothing when that is nothing.
 *
 * `after` may be a tool message's id, which is on the screen only as the
 * answer that holds it ([resultsId]): the cut is after that answer.
 */
private fun upTo(state: ChatState, after: String?): List<ChatMessage> {
    if (after == null) return emptyList()
    val at = state.messages.indexOfFirst { it.id == after || it.resultsId == after }
    return if (at == -1) state.messages else state.messages.subList(0, at + 1).toList()
}

/**
 * One AG-UI event.
 *
 * **The three no-ops of `docs/specs/wire.md` are here**, and they are what
 * lets a client re-attach without seeing anything twice: a `*_START` for a
 * message it already holds open, a `*_END` for one it does not hold, and the
 * terminal event of a run it has already seen end. Everything else arrives
 * once.
 *
 * It is also deliberately forgiving in the other direction — content for a
 * message no start was seen for opens one — because the alternative is an
 * answer that arrives and is not shown.
 */
private fun applied(state: ChatState, event: AguiEvent): ChatState = when (event) {
    is AguiEvent.RunStarted ->
        // The run is already known from the response's headers, which arrive
        // before any event does. Re-attaching never replays this one.
        if (state.runId == null) state.copy(runId = event.runId) else state

    is AguiEvent.TextMessageStart -> {
        // **Already held: nothing to do.** Held *open* is the no-op a
        // re-attach in the middle of a message relies on; held complete is
        // one this client already has from the store, and either way an id
        // stands for one message and never for a second copy of it.
        if (find(state, event.messageId) != null) {
            state
        } else {
            val started = ChatMessage(
                id = event.messageId,
                role = if (event.role == "user") "user" else "assistant",
                parts = emptyList(),
                state = MessageState.Running,
            )
            state.copy(
                messages = state.messages + started,
                writing = started.id,
                thinking = null,
            )
        }
    }

    is AguiEvent.TextMessageContent -> {
        val open = find(state, event.messageId)
        // A message whose opening this client never saw: open it. Being
        // forgiving here is what keeps an answer that arrives from being
        // dropped over a bracket that went missing.
        if (open == null) {
            applied(applied(state, opening(event.messageId)), event)
        } else if (open.state != MessageState.Running) {
            // One that is **already complete**: nothing to add to. It is the
            // store's now, and a delta arriving for it is a stream repeating
            // something it should not -- appending would say the answer twice.
            state
        } else {
            appended(state, event.messageId, ChatPart.Text(text = event.delta))
        }
    }

    is AguiEvent.TextMessageEnd -> {
        val ending = find(state, event.messageId)
        // Not held: the no-op for an end a re-attach derived for a message
        // this client never had open.
        if (ending?.state != MessageState.Running) {
            state
        } else {
            // **An answer that asked for tools is not over when its text is.**
            // A result may land on it after its end: it stays running until
            // the last one has, so that the calls are drawn as in progress.
            state.copy(
                messages = state.messages.map { message ->
                    if (message.id == event.messageId) {
                        message.copy(
                            state = if (unanswered(message)) MessageState.Running else MessageState.Stored,
                        )
                    } else {
                        message
                    }
                },
                writing = null,
                thinking = null,
            )
        }
    }

    is AguiEvent.ReasoningMessageStart -> {
        if (state.thinking == event.messageId) {
            state
        } else {
            val writing = state.writing
            // Thinking belongs to the answer that is open. The backend
            // announces the answer before anything it thinks
            // (`application/turns.py`), so there is nothing to do with a
            // stretch that belongs to no message.
            if (writing == null) {
                state
            } else {
                state.copy(
                    thinking = event.messageId,
                    messages = state.messages.map { message ->
                        if (message.id == writing) {
                            message.copy(
                                parts = message.parts + ChatPart.Text(id = event.messageId, text = "", reasoning = true),
                            )
                        } else {
                            message
                        }
                    },
                )
            }
        }
    }

    is AguiEvent.ReasoningMessageContent -> {
        val writing = state.writing
        if (writing == null) {
            state
        } else if (state.thinking != event.messageId) {
            // A stretch whose opening this client did not see: open it, then
            // append. A re-attach derives the same id from the same position,
            // so this is that stretch and not a second one.
            applied(
                applied(state, AguiEvent.ReasoningMessageStart(event.messageId)),
                event,
            )
        } else {
            appended(
                state,
                writing,
                ChatPart.Text(id = event.messageId, text = event.delta, reasoning = true),
            )
        }
    }

    is AguiEvent.ReasoningMessageEnd ->
        if (state.thinking == event.messageId) state.copy(thinking = null) else state

    is AguiEvent.ToolCallStart -> {
        // The answer the call is part of: the one the event names, else the
        // one being written. Opened if this client never saw its start, as
        // content is; **already held: nothing to do**, as a message start
        // already held is.
        val parent = event.parentMessageId ?: state.writing
        if (parent == null) {
            state
        } else {
            val holder = find(state, parent)
            if (holder == null) {
                applied(applied(state, opening(parent)), event)
            } else if (holder.state != MessageState.Running || callOf(holder, event.toolCallId) != null) {
                state
            } else {
                withMessage(state, parent) { message ->
                    message.copy(
                        parts = message.parts + ChatPart.ToolCall(
                            id = event.toolCallId,
                            name = event.toolCallName,
                            argsText = "",
                        ),
                    )
                }
            }
        }
    }

    is AguiEvent.ToolCallArgs -> {
        // For a call this client holds, in an answer still being written. A
        // delta for a call never announced is ignored -- there is no name to
        // open one under, and a re-attach always begins at or after the
        // call's start -- and one for an answer that is complete is a stream
        // repeating itself.
        val holder = holding(state, event.toolCallId)
        if (holder?.state != MessageState.Running) {
            state
        } else {
            withCall(state, holder.id, event.toolCallId) { call ->
                call.copy(argsText = call.argsText + event.delta)
            }
        }
    }

    is AguiEvent.ToolCallEnd -> {
        // The arguments are whole: what they parse to is what the tool is
        // called with, and what the renderer is handed as data. Nothing else
        // changes, so an end for a call already ended changes nothing.
        val holder = holding(state, event.toolCallId)
        if (holder == null) {
            state
        } else {
            withCall(state, holder.id, event.toolCallId) { call ->
                if (call.args != null) {
                    call
                } else {
                    val args = parsedArguments(call.argsText)
                    if (args == null) call else call.copy(args = args)
                }
            }
        }
    }

    is AguiEvent.ToolCallResult -> {
        // Drawn on the call that made it, wherever that is. One result per
        // call, so a result for a call that has one is a repeat. The tool
        // message it is part of is what the next message hangs under.
        val holder = holding(state, event.toolCallId)
        if (holder == null) {
            state
        } else if (callOf(holder, event.toolCallId)?.result != null) {
            state
        } else {
            withMessage(state, holder.id) { message ->
                val parts = message.parts.map { part ->
                    if (part is ChatPart.ToolCall && part.id == event.toolCallId) {
                        part.copy(result = event.content, isError = event.isError)
                    } else {
                        part
                    }
                }
                // **The last result ends the answer's running only once its
                // text has ended.** The backend keeps one answer open for the
                // whole turn, so the model may call another tool after this
                // result, on the same answer.
                val answered = message.copy(resultsId = event.messageId, parts = parts)
                if (message.state == MessageState.Running &&
                    state.writing != message.id &&
                    !unanswered(answered)
                ) {
                    answered.copy(state = MessageState.Stored)
                } else {
                    answered
                }
            }
        }
    }

    is AguiEvent.RunFinished -> {
        // **The terminal event of a run this client has already seen end.**
        // Reachable only from a re-attach at or past the last position: a
        // stream of its own run sets `runId` before its first event, so the
        // first ending always lands on a run this state knows about. A
        // message still open is closed all the same.
        if (state.runId == null && !anyRunning(state)) {
            state
        } else {
            ending(state, if (event.cancelled) MessageState.Cancelled else MessageState.Stored)
                .copy(ended = if (event.cancelled) ENDED_BADLY["cancelled"] else null)
        }
    }

    is AguiEvent.RunError -> {
        if (state.runId == null && !anyRunning(state)) {
            state
        } else {
            val said = saidFor(event.code)
            val after = ending(state, MessageState.Failed, said)
            // A run that failed before it announced anything has no message
            // to put the sentence on, so the thread says it instead.
            if (state.writing == null) after.copy(ended = said) else after
        }
    }
}

/** Whether an answer is still being written. */
private fun anyRunning(state: ChatState): Boolean =
    state.messages.any { it.state == MessageState.Running }

/** A `TEXT_MESSAGE_START` for a message whose start never arrived. */
private fun opening(messageId: String): AguiEvent =
    AguiEvent.TextMessageStart(messageId, "assistant")

/** That message, or nothing. */
private fun find(state: ChatState, id: String): ChatMessage? =
    state.messages.firstOrNull { it.id == id }

/** Whether that message made a call nothing has answered yet. */
private fun unanswered(message: ChatMessage): Boolean =
    message.parts.any { it is ChatPart.ToolCall && it.result == null }

/** That call of that message, or nothing. */
private fun callOf(message: ChatMessage, callId: String): ChatPart.ToolCall? =
    message.parts.filterIsInstance<ChatPart.ToolCall>().firstOrNull { it.id == callId }

/**
 * The message that holds that call, or nothing.
 *
 * From the end, since a call belongs to the latest answer in every case this
 * build has; the ids are the vendor's and unique within a run.
 */
private fun holding(state: ChatState, callId: String): ChatMessage? =
    state.messages.lastOrNull { callOf(it, callId) != null }

/**
 * That message changed, and every other as it was.
 *
 * **The same state when nothing changed**: a change that hands the message
 * back as it was is a no-op, and a no-op is the same state, which is what a
 * re-attach's repeated event must leave behind (`docs/specs/wire.md`).
 */
private fun withMessage(
    state: ChatState,
    messageId: String,
    change: (ChatMessage) -> ChatMessage,
): ChatState {
    var touched = false
    val messages = state.messages.map { message ->
        if (message.id != messageId) {
            message
        } else {
            val changed = change(message)
            touched = touched || changed != message
            changed
        }
    }
    return if (touched) state.copy(messages = messages) else state
}

/** That call of that message changed, and everything else as it was. */
private fun withCall(
    state: ChatState,
    messageId: String,
    callId: String,
    change: (ChatPart.ToolCall) -> ChatPart.ToolCall,
): ChatState = withMessage(state, messageId) { message ->
    var touched = false
    val parts = message.parts.map { part ->
        if (part !is ChatPart.ToolCall || part.id != callId) {
            part
        } else {
            val changed = change(part)
            touched = touched || changed != part
            changed
        }
    }
    if (touched) message.copy(parts = parts) else message
}

/**
 * The arguments a call streamed, as data; nothing when they are not an
 * object -- which the backend never stores, and which the renderer is then
 * left to read from the text.
 */
private fun parsedArguments(argsText: String): JsonObject? = try {
    (Json.parse(argsText) as? JsonObject)
} catch (_: JsonException) {
    null
}

/**
 * `piece` added to that message: onto its last part, or as a new one.
 *
 * **Onto the last part and no other.** An answer that thinks, says something
 * and thinks again holds three parts in the order it produced them, and a
 * delta belongs to whichever is open. Adding text to an earlier text part
 * would put a sentence in front of the thinking that came before it.
 */
private fun appended(state: ChatState, messageId: String, piece: ChatPart.Text): ChatState =
    withMessage(state, messageId) { message ->
        val last = message.parts.lastOrNull()
        if (last is ChatPart.Text && last.reasoning == piece.reasoning && last.id == piece.id) {
            message.copy(
                parts = message.parts.dropLast(1) + last.copy(text = last.text + piece.text),
            )
        } else {
            message.copy(parts = message.parts + piece)
        }
    }

/** The run is over: nothing is being written, and the answer stands as it is. */
private fun ending(state: ChatState, how: MessageState, detail: String? = null): ChatState = state.copy(
    runId = null,
    sending = false,
    writing = null,
    thinking = null,
    // **Every message still open, not only the one being written.** One
    // answer at a time is the rule and the platform keeps it, so there is
    // never more than one; a run that ends leaving two would leave the
    // second spinning for ever.
    messages = state.messages.map { message ->
        if (message.state == MessageState.Running) {
            message.copy(state = how, detail = detail ?: message.detail)
        } else {
            message
        }
    },
)

/**
 * The thread as the chat holds it: every tool message folded into the
 * answer before it.
 *
 * A tool message is the store's and no bubble on the screen: its results are
 * drawn on the calls that made them, and the answer remembers it as what the
 * next message hangs under ([resultsId]). One that follows anything but an
 * answer -- which the format does not allow -- is dropped rather than drawn
 * under it.
 *
 * **An answer whose calls were never answered** is the store's record of a
 * batch that did not finish: still running when it is the last message and
 * a run is in flight (its results are what the stream will bring), and
 * otherwise over the way the run was -- interrupted, with the sentence that
 * says so, or cancelled.
 */
private fun folded(
    messages: List<Message>,
    runId: String?,
    endedState: String?,
    endedBadly: String?,
): List<ChatMessage> {
    val thread = mutableListOf<ChatMessage>()
    for (message in messages) {
        if (message.role != "tool") {
            // The controller stores an answer with its results in it.
            val own = message.parts.any { it is Part.ToolResult }
            thread += if (own) answered(held(message), message) else held(message)
            continue
        }
        val answer = thread.lastOrNull()
        if (answer?.role != "assistant") continue
        thread[thread.lastIndex] = answered(answer, message)
    }
    return thread.mapIndexed { at, message ->
        if (message.role != "assistant" || message.state == MessageState.Failed) {
            message
        } else if (!unanswered(message)) {
            message
        } else if (at == thread.lastIndex && runId != null) {
            message.copy(state = MessageState.Running)
        } else {
            val failed = at == thread.lastIndex &&
                (endedState == "failed" || endedState == "interrupted")
            if (failed) {
                message.copy(
                    state = MessageState.Failed,
                    detail = endedBadly ?: message.detail,
                )
            } else {
                message.copy(state = MessageState.Cancelled)
            }
        }
    }
}

/** That answer with the results of that tool message on its calls. */
private fun answered(answer: ChatMessage, results: Message): ChatMessage {
    val found = results.parts
        .filterIsInstance<Part.ToolResult>()
        .associateBy { it.callId }
    return answer.copy(
        resultsId = results.id,
        parts = answer.parts.map { part ->
            if (part is ChatPart.ToolCall) {
                val result = found[part.id]
                if (result == null) part else part.copy(result = result.text, isError = result.isError)
            } else {
                part
            }
        },
    )
}

/** One message of the API's, as the chat holds one; never a tool message. */
private fun held(message: Message): ChatMessage = ChatMessage(
    id = message.id,
    role = if (message.role == "user") "user" else "assistant",
    // Reasoning is shown and never stored, so a message that came out of the
    // store has text and calls in it and nothing else; a result is folded
    // into its call ([answered]).
    parts = message.parts.flatMap { part ->
        when (part) {
            is Part.Text -> listOf(ChatPart.Text(text = part.text))
            is Part.ToolCall -> listOf(
                ChatPart.ToolCall(
                    id = part.callId,
                    name = part.name,
                    argsText = Json.write(part.arguments),
                    args = part.arguments,
                ),
            )
            is Part.ToolResult -> emptyList()
        }
    },
    // **An answer whose turn failed is stored**, with what it did before it
    // failed, and it says so where the answer is (`docs/specs/ui.md`).
    state = if (message.failed) MessageState.Failed else MessageState.Stored,
    detail = if (message.failed) ENDED_BADLY["failed"] else null,
)

/**
 * Whether the store is still saying exactly what this state already holds.
 *
 * Only what is drawn: who said it, and what it says.
 */
private fun unchanged(already: ChatMessage, fresh: ChatMessage): Boolean =
    already.role == fresh.role &&
        already.state == fresh.state &&
        already.detail == fresh.detail &&
        already.resultsId == fresh.resultsId &&
        already.parts.size == fresh.parts.size &&
        already.parts.zip(fresh.parts).all { (part, other) -> samePart(part, other) }

/** Whether two pieces of a message are the same piece. */
private fun samePart(part: ChatPart, other: ChatPart): Boolean = when {
    part is ChatPart.ToolCall && other is ChatPart.ToolCall ->
        part.id == other.id &&
            part.name == other.name &&
            sameArguments(part, other) &&
            part.result == other.result &&
            part.isError == other.isError
    part is ChatPart.Text && other is ChatPart.Text ->
        part.id == other.id && part.text == other.text && part.reasoning == other.reasoning
    else -> false
}

/**
 * Whether two calls have the same arguments: as data where both sides have
 * them, which the store's spelling of the JSON and the model's need not
 * share, and as the text otherwise.
 */
private fun sameArguments(one: ChatPart.ToolCall, other: ChatPart.ToolCall): Boolean =
    if (one.args != null && other.args != null) {
        one.args == other.args
    } else {
        one.argsText == other.argsText
    }

/**
 * What a new question goes after: the end of the thread, or just before it.
 *
 * Usually the end itself. **Unless the end is a question nobody answered** --
 * what a cancelled or interrupted run leaves behind; a failed one stores its
 * answer -- and then it is the message before that question: the new one
 * stands where the unanswered one stood.
 */
fun under(state: ChatState): String? {
    val tail = state.messages.lastOrNull() ?: return null
    val parent = if (tail.role == "user") state.messages.getOrNull(state.messages.size - 2) else tail
    return parent?.let { storedEnd(it) }
}

/** The last message of the store's at that one: its tool message, or itself. */
private fun storedEnd(message: ChatMessage): String = message.resultsId ?: message.id

/**
 * The message before that one on the screen, and nothing for the first.
 *
 * Where an edit of a question is cut: the question is replaced by a new one,
 * so what was before it is what the thread goes on from.
 */
fun parentOf(messages: List<ChatMessage>, messageId: String): String? {
    val at = messages.indexOfFirst { it.id == messageId }
    if (at <= 0) return null
    return messages[at - 1].id
}

/**
 * The question of the turn that message is part of, or nothing for none.
 *
 * **A regeneration replaces the turn**, and a turn with tools in it is
 * several answers -- the one that called, the one after the results -- so the
 * message before the regenerated one on the screen is not always the
 * question. The cut is made at the question: the nearest one at or before the
 * message.
 */
fun turnStart(state: ChatState, messageId: String): String? {
    val at = state.messages.indexOfFirst { it.id == messageId }
    for (back in at downTo 0) {
        val message = state.messages[back]
        if (message.role == "user") return message.id
    }
    return null
}

/**
 * What a new message in a conversation that exists asks the backend for.
 *
 * A reply under the end of the thread ([under]). **Unless the end is a stored
 * question nobody answered**: the new message replaces it, so it is an edit
 * of that question, and the backend works out where the new version hangs.
 * A question this chat has not sent yet is not the backend's to edit, and the
 * reply goes under what is before it.
 */
sealed interface AskedIn {
    /** A new question under a message. */
    data class Reply(val text: String, val parentId: String) : AskedIn

    /** A new version of a question. */
    data class Edit(val text: String, val edit: String) : AskedIn
}

/** What that message goes after, in the store's own ids. */
fun askedIn(state: ChatState, text: String): AskedIn? {
    val tail = state.messages.lastOrNull()
    if (tail?.role == "user" && !isUnsent(tail.id)) {
        return AskedIn.Edit(text, tail.id)
    }
    val parentId = under(state) ?: return null
    return AskedIn.Reply(text, parentId)
}

/**
 * What a new message under `parentId` hangs under in the store.
 *
 * The runtime names the message before it on the screen; where that is an
 * answer whose calls a tool message answered, the store's parent is that
 * tool message, and an edit or a question sent under the answer itself would
 * leave the results off the path the model sees.
 */
fun storedParent(state: ChatState, parentId: String?): String? {
    if (parentId == null) return null
    val parent = find(state, parentId) ?: return parentId
    return storedEnd(parent)
}

/**
 * What a message of ours that the server has never seen is called.
 *
 * A send puts the question on the screen before the turn has been accepted,
 * and until the conversation is read again that message has an id no route
 * would answer for. The prefix is how everything that would put an id into a
 * request tells the two apart. No id the backend issues holds a colon (they
 * are uuids).
 */
const val UNSENT = "unsent:"

/** Whether that is a message the server has never been told about. */
fun isUnsent(id: String?): Boolean = id != null && id.startsWith(UNSENT)
