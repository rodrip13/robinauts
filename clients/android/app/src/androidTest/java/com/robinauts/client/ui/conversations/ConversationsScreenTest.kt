// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.conversations

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.robinauts.client.core.model.ConversationSummary
import com.robinauts.client.ui.theme.RobinautsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The list of conversations, drawn.
 *
 * **The screen is stateless**, so this draws it with a state the test
 * writes: what it shows is what it is given, and what the person does is
 * said upwards.
 */
@RunWith(AndroidJUnit4::class)
class ConversationsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theConversationsAreDrawn() {
        compose.setContent {
            RobinautsTheme {
                ConversationsScreen(
                    state = ConversationsUiState(
                        conversations = listOf(
                            conversation("c1", "Why do robins sing?", running = false),
                            conversation("c2", "And at dawn?", running = true),
                        ),
                    ),
                    onOpen = { },
                    onNew = { },
                    onRefresh = { },
                    onUnpair = { },
                )
            }
        }
        compose.onNodeWithText("Why do robins sing?").assertIsDisplayed()
        compose.onNodeWithText("And at dawn?").assertIsDisplayed()
    }

    @Test
    fun anEmptyListSaysSo() {
        compose.setContent {
            RobinautsTheme {
                ConversationsScreen(
                    state = ConversationsUiState(),
                    onOpen = { },
                    onNew = { },
                    onRefresh = { },
                    onUnpair = { },
                )
            }
        }
        compose.onNodeWithText("No conversations yet.").assertIsDisplayed()
    }

    @Test
    fun aConversationThatIsOpenedIsSaid() {
        var opened = ""
        compose.setContent {
            RobinautsTheme {
                ConversationsScreen(
                    state = ConversationsUiState(
                        conversations = listOf(conversation("c1", "Why do robins sing?")),
                    ),
                    onOpen = { opened = it },
                    onNew = { },
                    onRefresh = { },
                    onUnpair = { },
                )
            }
        }
        compose.onNodeWithText("Why do robins sing?").performClick()
        assertEquals("c1", opened)
    }

    /** A conversation of the API's. */
    private fun conversation(id: String, title: String, running: Boolean = false) =
        ConversationSummary(
            id = id,
            title = title,
            agent = "ada",
            model = "sonnet",
            projectId = "p",
            createdAt = "",
            updatedAt = "",
            running = running,
        )
}
