// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.robinauts.client.core.chat.ChatMessage
import com.robinauts.client.core.chat.ChatPart
import com.robinauts.client.core.chat.ChatState
import com.robinauts.client.core.chat.MessageState
import com.robinauts.client.ui.theme.RobinautsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The chat, drawn.
 *
 * **The screen is stateless**, so this draws it with a state the test
 * writes: the thread it shows, the answer that is being written, and what
 * the person does about it.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theThreadIsDrawn() {
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(
                        messages = listOf(
                            message("q", "user", "why?"),
                            message("a", "assistant", "because"),
                        ),
                    ),
                    title = "Why",
                    onBack = { },
                    onDraftChange = { },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("why?").assertIsDisplayed()
        compose.onNodeWithText("because").assertIsDisplayed()
    }

    @Test
    fun anEmptyChatSaysSo() {
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(),
                    title = "",
                    onBack = { },
                    onDraftChange = { },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("Ask something to begin.").assertIsDisplayed()
    }

    @Test
    fun aMessageThatIsTypedIsSaid() {
        var written = ""
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(),
                    title = "",
                    onBack = { },
                    onDraftChange = { written = it },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("Message").performTextInput("why?")
        assertEquals("why?", written)
    }

    @Test
    fun aCallIsDrawnAsData() {
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(
                        messages = listOf(
                            message(
                                "a",
                                "assistant",
                                "",
                                extra = listOf(
                                    ChatPart.ToolCall(
                                        id = "c1",
                                        name = "server__tool",
                                        argsText = """{"path":"a"}""",
                                    ),
                                ),
                            ),
                        ),
                    ),
                    title = "",
                    onBack = { },
                    onDraftChange = { },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("Tool call: server__tool").assertIsDisplayed()
        compose.onNodeWithText("""{"path":"a"}""").assertIsDisplayed()
    }

    @Test
    fun anAnswerThatFailedOffersToTryAgain() {
        var again = ""
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(
                        messages = listOf(
                            message("a", "assistant", "because", state = MessageState.Failed),
                        ),
                    ),
                    title = "",
                    onBack = { },
                    onDraftChange = { },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { again = it },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("Try again").performClick()
        assertEquals("a", again)
    }

    @Test
    fun aQuestionCanBeEdited() {
        var edited = ""
        compose.setContent {
            RobinautsTheme {
                ChatScreen(
                    state = state(messages = listOf(message("q", "user", "why?"))),
                    title = "",
                    onBack = { },
                    onDraftChange = { },
                    onSend = { },
                    onStop = { },
                    onBeginEdit = { edited = it.id },
                    onEditTextChange = { },
                    onSubmitEdit = { },
                    onCancelEdit = { },
                    onRegenerate = { },
                    onChooseAgent = { },
                )
            }
        }
        compose.onNodeWithText("Edit").performClick()
        assertEquals("q", edited)
        assertTrue(edited.isNotEmpty())
    }

    /** The state of a chat, as the screen is given it. */
    private fun state(messages: List<ChatMessage> = emptyList()): ChatUiState = ChatUiState(
        conversationId = "c",
        chat = ChatState(conversationId = "c", messages = messages),
    )

    /** A message, as the chat holds one. */
    private fun message(
        id: String,
        role: String,
        text: String,
        state: MessageState = MessageState.Stored,
        extra: List<ChatPart> = emptyList(),
    ): ChatMessage = ChatMessage(
        id = id,
        role = role,
        parts = listOf(ChatPart.Text(text = text)) + extra,
        state = state,
    )
}
