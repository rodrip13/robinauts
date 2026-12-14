// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.domain

/**
 * The change feed, as the interface sees it.
 *
 * A version that grows when something of the person changes somewhere, and
 * a way of waiting for it to grow (`docs/specs/wire.md`). The feed only
 * signals: what changed is read again, not told.
 */
interface ChangeFeedPort {
    /** The version the person is at now. */
    suspend fun version(): Int

    /**
     * The version, once it is not the one that was asked about.
     *
     * [timeoutSeconds] is how long the wait is before the unchanged version
     * is answered anyway.
     */
    suspend fun await(after: Int, timeoutSeconds: Int): Int
}
