// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The places of the app.
 *
 * **A route that matches another route opens the wrong thing.** The route of
 * a conversation that exists is a pattern, and a route that fits the pattern
 * is a conversation whose id happens to be whatever is in it. The new
 * conversation is therefore a route of its own, with a segment the pattern
 * cannot hold.
 */
class RoutesTest {

    @Test
    fun `the conversations are a place of their own`() {
        assertFalse(matches(Routes.CHAT, Routes.CONVERSATIONS))
        assertFalse(matches(Routes.CHAT, Routes.CHAT_NEW))
    }

    @Test
    fun `a conversation that exists is reached by its id`() {
        assertTrue(matches(Routes.CHAT, Routes.chat("6b1f0f4e-0000-4000-8000-000000000000")))
        assertFalse(matches(Routes.CHAT, Routes.chat("a/b")))
    }

    /** Whether that route is the one that pattern names. */
    private fun matches(pattern: String, route: String): Boolean {
        val parts = pattern.split('/')
        val segments = route.split('/')
        if (parts.size != segments.size) return false
        return parts.indices.all { at ->
            parts[at].startsWith("{") || parts[at] == segments[at]
        }
    }
}
