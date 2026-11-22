// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.navigation

/** The places the app has. */
object Routes {
    /** The list of conversations. */
    const val CONVERSATIONS = "conversations"

    /** A conversation that does not exist yet. */
    const val CHAT_NEW = "chat/new"

    /** A conversation that does. */
    const val CHAT = "chat/{conversationId}"

    /** That conversation. */
    fun chat(conversationId: String): String = "chat/$conversationId"
}
