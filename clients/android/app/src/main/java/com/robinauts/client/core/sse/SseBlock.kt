// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.sse

/**
 * One block of a stream that carried data.
 *
 * A block is a run of lines ended by a blank one; a block with no `data:` in
 * it is not a block this reader hands over.
 */
data class SseBlock(
    /**
     * The `id:` field: a position in the run, or nothing.
     *
     * This is **not** the browser's "last event id" state machine: the parser
     * hands each block the id it carried, and the client above decides what
     * the last **real** position was. The backend numbers only the last wire
     * event derived from each of the run's own events, so a block without an
     * id is never something to re-attach after (`docs/specs/wire.md`).
     */
    val id: String?,
    /** The `event:` field, which is the AG-UI type here. */
    val event: String?,
    /** Every `data:` line of the block, joined with newlines. */
    val data: String,
)
