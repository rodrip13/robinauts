// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.navigation

/** The places the app has. */
object Routes {
    /** The list of conversations. */
    const val CONVERSATIONS = "conversations"

    /**
     * A conversation that does not exist yet.
     *
     * **One segment of its own, and not `chat/new`.** The route of a
     * conversation that exists is a pattern with two segments, and a route
     * that begins with `chat` would match it: `chat/new` would open the
     * conversation whose id is `new`, which is no conversation at all.
     */
    const val CHAT_NEW = "new"

    /** A conversation that does. */
    const val CHAT = "chat/{conversationId}"

    /** That conversation. */
    fun chat(conversationId: String): String = "chat/$conversationId"
}
