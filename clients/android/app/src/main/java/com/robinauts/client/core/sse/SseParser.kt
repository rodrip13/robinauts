// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.sse

/** A block, or a line, past the bound the stream is read with. */
class SseOverflowException(message: String) : Exception(message)

/**
 * The reader of server-sent events.
 *
 * A port of `frontend/src/chat/agui/sse.ts`, translated rather than copied:
 * the behaviour is the one the backend and the tests of the frontend agree
 * on, and the shape is Kotlin's.
 *
 * The format, as the WHATWG specification has it and as
 * `backend/tests/sse.py` reads it on the other side:
 *
 * - a block is a run of lines ended by a blank one;
 * - a line is `field: value`, with **one** optional space after the colon;
 * - a line beginning with `:` is a comment, which is what the backend's
 *   `: keep-alive` is, and it carries no block of its own;
 * - `data:` may appear more than once in a block and the values are joined
 *   with newlines;
 * - lines end with `\n`, `\r\n` or `\r`, and a chunk may end between the two
 *   halves of a `\r\n`;
 * - a field this reader does not know is ignored, and so is a block that
 *   carried no `data:` at all.
 *
 * **The bound.** The stream is ours, and the longest thing the backend ever
 * writes in one block is a message's deltas, which are small. A line or a
 * block past [MAX_BLOCK] is a bug of ours or something in front of the
 * deployment writing something else entirely, and either way holding it in a
 * string that grows without bound is how a phone runs out of memory over a
 * connection nobody is watching. Four mebibytes is four times the bound the
 * wire puts on a *request* body (`docs/specs/wire.md`), so nothing legitimate
 * is near it.
 */
class SseParser(private val maxBlock: Int = MAX_BLOCK) {
    private var buffer = StringBuilder()
    private var pending = mutableListOf<String>()

    /** How much of one block has been held so far, for the bound above. */
    private var held = 0

    /**
     * Where the last search stopped.
     *
     * Carried across chunks, so that a line arriving in a hundred of them is
     * scanned once rather than a hundred times: nothing before this holds a
     * line ending, and the only character that can gain one is the `\r` held
     * back at the very end.
     */
    private var scanFrom = 0

    /** The blocks that chunk completed, in order. */
    fun feed(chunk: String): List<SseBlock> {
        buffer.append(chunk)
        val blocks = mutableListOf<SseBlock>()
        while (true) {
            val cut = split(buffer.toString(), scanFrom)
            if (cut == null) {
                scanFrom = if (buffer.isEmpty()) 0 else buffer.length - 1
                break
            }
            buffer = StringBuilder(cut.rest)
            scanFrom = 0
            if (cut.line.isNotEmpty()) {
                held += cut.line.length
                if (held > maxBlock) throw overflowed()
                pending.add(cut.line)
                continue
            }
            val block = dispatch(pending)
            pending = mutableListOf()
            held = 0
            if (block != null) blocks.add(block)
        }
        if (held + buffer.length > maxBlock) throw overflowed()
        return blocks
    }

    /**
     * The block the stream ended with, if it ended with a complete one.
     *
     * The backend always writes a blank line, and a proxy that cut the
     * connection mid-block is exactly the case a half-written block must not
     * be read as whole — so what is left is used only when it is a complete
     * block, which here means it carries data.
     */
    fun finish(): SseBlock? = dispatch(pending)

    private fun overflowed(): SseOverflowException =
        SseOverflowException("this answer's stream sent a block longer than anything we send")

    /**
     * The first whole line of `text` at or after `from`, and what follows it.
     *
     * A `\r` at the very end is held back rather than read as a line ending:
     * the `\n` that would make it one ending rather than two may be the first
     * byte of the next chunk. `from` is where a previous search gave up, which
     * is never past a line ending for exactly that reason.
     */
    private fun split(text: String, from: Int): Cut? {
        var at = from
        while (at < text.length) {
            when (text[at]) {
                '\n' -> return Cut(text.substring(0, at), text.substring(at + 1))
                '\r' -> {
                    if (at == text.length - 1) break
                    val after = if (text[at + 1] == '\n') at + 2 else at + 1
                    return Cut(text.substring(0, at), text.substring(after))
                }
            }
            at += 1
        }
        return null
    }

    /** One line's worth of a cut. */
    private class Cut(val line: String, val rest: String)

    /** One block's lines as a block, or nothing where it carried no data. */
    private fun dispatch(lines: List<String>): SseBlock? {
        val data = mutableListOf<String>()
        var id: String? = null
        var event: String? = null
        for (line in lines) {
            // A comment. The backend's heartbeat is one, and so is anything
            // else a deployment writes to keep a connection open.
            if (line.startsWith(":")) continue
            val colon = line.indexOf(':')
            val field = if (colon == -1) line else line.substring(0, colon)
            var value = if (colon == -1) "" else line.substring(colon + 1)
            if (value.startsWith(" ")) value = value.substring(1)
            when (field) {
                "data" -> data.add(value)
                "id" -> id = value
                "event" -> event = value
                // Anything else -- `retry:`, a field of a future version -- is
                // ignored, which is what the format asks of a client.
            }
        }
        if (data.isEmpty()) return null
        return SseBlock(id, event, data.joinToString("\n"))
    }

    companion object {
        /**
         * How much of one line, and of one block, is read before giving up.
         *
         * In UTF-16 units rather than bytes, because that is what a `String`
         * measures; for anything but astral characters the two are the same,
         * and the point of the bound is the order of magnitude.
         */
        const val MAX_BLOCK = 4 * 1024 * 1024
    }
}
