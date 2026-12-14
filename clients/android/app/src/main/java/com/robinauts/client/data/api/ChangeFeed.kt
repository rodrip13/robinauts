// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.api

import com.robinauts.client.data.http.HttpPort
import com.robinauts.client.domain.ChangeFeedPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The change feed: a version that grows when something of the person
 * changes somewhere (`docs/specs/wire.md`).
 *
 * **The feed only signals.** Its answer holds the version and nothing about
 * any conversation, so a client that sees a new version reads what it shows
 * again — the conversation list and the open conversation. Nothing here knows
 * what changed, and nothing here guesses.
 *
 * **Waiting is the other half of it.** Asked with `after`, the route holds
 * the answer while the version is the one it was given and answers as soon
 * as it is not, or with the unchanged version once the timeout is up. That
 * is what a page left open follows another client through: one request, held
 * open, instead of a poll every second.
 */
class ChangeFeed(private val http: HttpPort) : ChangeFeedPort {

    /** The version the person is at now. */
    override suspend fun version(): Int = withContext(Dispatchers.IO) {
        readObject(http.get("/robinauts/api/changes").body).optInt("version") ?: 0
    }

    /**
     * The version, once it is not the one that was asked about.
     *
     * [timeoutSeconds] is how long the route holds the answer while nothing
     * has changed. It is the client's own wait, not the server's: a phone
     * that is told to wait half a minute and gets nothing back has not
     * failed, and asks again.
     */
    override suspend fun await(after: Int, timeoutSeconds: Int): Int = withContext(Dispatchers.IO) {
        val body = readObject(
            http.get("/robinauts/api/changes?after=$after&timeout=$timeoutSeconds").body,
        )
        body.optInt("version") ?: after
    }
}
