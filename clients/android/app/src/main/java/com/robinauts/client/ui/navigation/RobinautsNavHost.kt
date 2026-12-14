// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.robinauts.client.AppContainer
import com.robinauts.client.core.chat.text
import com.robinauts.client.ui.chat.ChatEvent
import com.robinauts.client.ui.chat.ChatViewModel
import com.robinauts.client.ui.conversations.ConversationsViewModel
import kotlinx.coroutines.launch

/**
 * The places of the app, and how one gets to another.
 *
 * **Two places.** The list of conversations, and the chat of one of them —
 * with a third for a conversation that does not exist yet, which becomes
 * the second as soon as the first question has been sent.
 */
@Composable
fun RobinautsNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()

    NavHost(navController = nav, startDestination = Routes.CONVERSATIONS) {
        composable(Routes.CONVERSATIONS) {
            val viewModel: ConversationsViewModel = viewModel(factory = container.conversations())
            val state by viewModel.state.collectAsStateWithLifecycle()
            com.robinauts.client.ui.conversations.ConversationsScreen(
                state = state,
                onOpen = { nav.navigate(Routes.chat(it)) },
                onNew = { nav.navigate(Routes.CHAT_NEW) },
                onRefresh = viewModel::refresh,
                onUnpair = { scope.launch { container.forget() } },
            )
        }

        composable(
            route = Routes.CHAT,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { entry ->
            val conversationId = entry.arguments?.getString("conversationId")
            val viewModel: ChatViewModel = viewModel(factory = container.chat(conversationId))
            val state by viewModel.state.collectAsStateWithLifecycle()
            // **A conversation that did not exist now does.** The screen goes
            // to it, and the way it was is taken off the stack, so the back
            // button goes to the list and not to a page that is not there.
            LaunchedEffect(viewModel) {
                viewModel.events.collect { event ->
                    when (event) {
                        is ChatEvent.Opened -> nav.navigate(Routes.chat(event.conversationId)) {
                            popUpTo(Routes.CHAT_NEW) { inclusive = true }
                        }
                    }
                }
            }
            com.robinauts.client.ui.chat.ChatScreen(
                state = state,
                title = state.title,
                onBack = { nav.popBackStack() },
                onDraftChange = viewModel::setDraft,
                onSend = viewModel::send,
                onStop = viewModel::cancel,
                onBeginEdit = { message ->
                    viewModel.beginEdit(message.id, message.text())
                },
                onEditTextChange = viewModel::setEditText,
                onSubmitEdit = viewModel::submitEdit,
                onCancelEdit = viewModel::cancelEdit,
                onRegenerate = viewModel::regenerate,
                onChooseAgent = viewModel::chooseAgent,
            )
        }

        composable(Routes.CHAT_NEW) {
            val viewModel: ChatViewModel = viewModel(factory = container.chat(null))
            val state by viewModel.state.collectAsStateWithLifecycle()
            LaunchedEffect(viewModel) {
                viewModel.events.collect { event ->
                    when (event) {
                        is ChatEvent.Opened -> nav.navigate(Routes.chat(event.conversationId)) {
                            popUpTo(Routes.CHAT_NEW) { inclusive = true }
                        }
                    }
                }
            }
            com.robinauts.client.ui.chat.ChatScreen(
                state = state,
                title = "",
                onBack = { nav.popBackStack() },
                onDraftChange = viewModel::setDraft,
                onSend = viewModel::send,
                onStop = viewModel::cancel,
                onBeginEdit = { message ->
                    viewModel.beginEdit(message.id, message.text())
                },
                onEditTextChange = viewModel::setEditText,
                onSubmitEdit = viewModel::submitEdit,
                onCancelEdit = viewModel::cancelEdit,
                onRegenerate = viewModel::regenerate,
                onChooseAgent = viewModel::chooseAgent,
            )
        }
    }
}

/** The screen that says the app is waking up. */
@Composable
fun LoadingScreen() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}
