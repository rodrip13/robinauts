// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.robinauts.client.R
import com.robinauts.client.core.chat.ChatMessage
import com.robinauts.client.core.chat.MessageState
import com.robinauts.client.core.model.Agent
import com.robinauts.client.ui.common.text

/**
 * The chat.
 *
 * **Stateless.** What it holds is given to it, and what the person does is
 * said upwards: the screen draws the state the reducer holds and nothing
 * else, which is what lets a test draw a thread without a server behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    title: String,
    onBack: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onBeginEdit: (ChatMessage) -> Unit,
    onEditTextChange: (String) -> Unit,
    onSubmitEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onRegenerate: (String) -> Unit,
    onChooseAgent: (String) -> Unit,
) {
    val chat = state.chat
    val running = chat.runId != null
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = title.ifEmpty { stringResource(R.string.chat_title_new) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (running) {
                        StopButton(onStop = onStop)
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            val failure = chat.failure
            if (failure != null) {
                NoticeLine(text = failure.text())
            }
            chat.ended?.let { NoticeLine(text = it) }
            state.notice?.let { NoticeLine(text = it.text()) }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (chat.messages.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    ) {
                        items(chat.messages.asReversed(), key = { it.id }) { message ->
                            MessageView(
                                message = message,
                                canEdit = !running && message.role == "user",
                                onBeginEdit = onBeginEdit,
                                onRegenerate = onRegenerate,
                            )
                        }
                    }
                }
            }

            if (state.conversationId == null) {
                AgentChooser(
                    agents = state.agents,
                    chosen = state.agentId,
                    onChoose = onChooseAgent,
                )
            }

            if (state.editingId != null) {
                EditBox(
                    text = state.editingText,
                    onTextChange = onEditTextChange,
                    onSubmit = onSubmitEdit,
                    onCancel = onCancelEdit,
                )
            } else {
                Composer(
                    text = state.draft,
                    hint = if (state.conversationId == null) {
                        stringResource(R.string.composer_hint_new)
                    } else {
                        stringResource(R.string.composer_hint)
                    },
                    onTextChange = onDraftChange,
                    onSend = onSend,
                )
            }
        }
    }
}

/** A line that says something about the run. */
@Composable
private fun NoticeLine(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
    }
}

/**
 * The button that stops the run.
 *
 * **A square, drawn here.** It is the one glyph that means "stop", and it
 * is drawn rather than looked up: the icons this build has are the ones the
 * platform ships, and a shape is a shape.
 */
@Composable
private fun StopButton(onStop: () -> Unit) {
    IconButton(onClick = onStop) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.onSurface),
        )
    }
}

/** The agents a conversation that does not exist yet can be about. */
@Composable
private fun AgentChooser(
    agents: List<Agent>,
    chosen: String?,
    onChoose: (String) -> Unit,
) {
    if (agents.isEmpty()) {
        Text(
            text = stringResource(R.string.chat_no_agent),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
        return
    }
    Text(
        text = stringResource(R.string.chat_choose_agent),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 8.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (agent in agents) {
            TextButton(onClick = { onChoose(agent.id) }) {
                Text(
                    text = agent.title.ifEmpty { agent.id },
                    style = if (agent.id == chosen) {
                        MaterialTheme.typography.labelLarge
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = if (agent.id == chosen) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

/** One message, as the chat draws it. */
@Composable
private fun MessageView(
    message: ChatMessage,
    canEdit: Boolean,
    onBeginEdit: (ChatMessage) -> Unit,
    onRegenerate: (String) -> Unit,
) {
    val mine = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .padding(vertical = 4.dp),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            for (part in message.parts) {
                when (part) {
                    is com.robinauts.client.core.chat.ChatPart.Text -> {
                        if (part.reasoning) {
                            ReasoningBlock(part.text)
                        } else {
                            Text(
                                text = part.text,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (mine) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    )
                                    .padding(12.dp),
                            )
                        }
                    }

                    is com.robinauts.client.core.chat.ChatPart.ToolCall ->
                        ToolCallView(part)
                }
            }
            if (message.state == MessageState.Failed) {
                Text(
                    text = message.detail ?: stringResource(R.string.chat_message_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (mine && canEdit) {
                    TextButton(onClick = { onBeginEdit(message) }) {
                        Text(stringResource(R.string.action_edit))
                    }
                }
                if (!mine && message.state == MessageState.Failed) {
                    TextButton(onClick = { onRegenerate(message.id) }) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            }
        }
    }
}

/**
 * A stretch of thinking.
 *
 * **It is shown and never stored** (`docs/specs/wire.md`), so it is drawn
 * apart from what the answer says: what the model thought of is not what it
 * said.
 */
@Composable
private fun ReasoningBlock(text: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = stringResource(R.string.chat_thinking),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The composer: what the person types into. */
@Composable
private fun Composer(
    text: String,
    hint: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text(hint) },
            maxLines = 6,
        )
        IconButton(onClick = onSend, enabled = text.isNotBlank()) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.action_send),
            )
        }
    }
}

/** The edit box: the new version of a question. */
@Composable
private fun EditBox(
    text: String,
    onTextChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Text(
            text = stringResource(R.string.composer_edit_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.composer_edit_hint)) },
                maxLines = 6,
            )
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
            IconButton(onClick = onSubmit, enabled = text.isNotBlank()) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.action_send),
                )
            }
        }
    }
}
