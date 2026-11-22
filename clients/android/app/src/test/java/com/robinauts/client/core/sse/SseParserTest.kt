// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.sse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * The reader of server-sent events.
 *
 * The rules of the format, as the backend writes them and as
 * `backend/tests/sse.py` reads them on the other side.
 */
class SseParserTest {

    @Test
    fun `a block is a run of lines ended by a blank one`() {
        val blocks = SseParser().feed("data: one\n\ndata: two\n\n")
        assertEquals(2, blocks.size)
        assertEquals("one", blocks[0].data)
        assertEquals("two", blocks[1].data)
    }

    @Test
    fun `the id and the event of a block are read`() {
        val block = SseParser().feed("id: 42\nevent: TEXT_MESSAGE_CONTENT\ndata: {}\n\n").single()
        assertEquals("42", block.id)
        assertEquals("TEXT_MESSAGE_CONTENT", block.event)
        assertEquals("{}", block.data)
    }

    @Test
    fun `a comment carries no block of its own`() {
        val blocks = SseParser().feed(": keep-alive\ndata: one\n\n")
        assertEquals(1, blocks.size)
        assertEquals("one", blocks[0].data)
    }

    @Test
    fun `a block that carried no data is not a block`() {
        assertEquals(0, SseParser().feed("id: 42\n\n").size)
    }

    @Test
    fun `data may come more than once and the values are joined`() {
        val block = SseParser().feed("data: one\ndata: two\n\n").single()
        assertEquals("one\ntwo", block.data)
    }

    @Test
    fun `a field this reader does not know is ignored`() {
        val block = SseParser().feed("retry: 500\nfuture: x\ndata: one\n\n").single()
        assertEquals("one", block.data)
    }

    @Test
    fun `a line may end with a carriage return and a line feed`() {
        val blocks = SseParser().feed("data: one\r\n\r\ndata: two\r\n\r\n")
        assertEquals(2, blocks.size)
        assertEquals("one", blocks[0].data)
        assertEquals("two", blocks[1].data)
    }

    @Test
    fun `a chunk may end between the two halves of a line ending`() {
        val parser = SseParser()
        assertEquals(0, parser.feed("data: one\r").size)
        val blocks = parser.feed("\n\r\n")
        assertEquals(1, blocks.size)
        assertEquals("one", blocks[0].data)
    }

    @Test
    fun `a block that arrives in pieces is one block`() {
        val parser = SseParser()
        assertEquals(0, parser.feed("data: on").size)
        assertEquals(0, parser.feed("e\n").size)
        val blocks = parser.feed("\n")
        assertEquals(1, blocks.size)
        assertEquals("one", blocks[0].data)
    }

    @Test
    fun `one space after the colon is not part of the value`() {
        val block = SseParser().feed("data:one\n\n").single()
        assertEquals("one", block.data)
    }

    @Test
    fun `what is left at the end is used when it carries data`() {
        val parser = SseParser()
        parser.feed("data: one\n")
        val block = parser.finish()
        assertEquals("one", block?.data)
    }

    @Test
    fun `what is left at the end is nothing when it carries no data`() {
        val parser = SseParser()
        parser.feed("id: 42\n")
        assertNull(parser.finish())
    }

    @Test
    fun `a block longer than the bound is refused`() {
        try {
            SseParser(maxBlock = 64).feed("data: " + "x".repeat(128) + "\n\n")
            fail("the block was read")
        } catch (_: SseOverflowException) {
            // The refusal is the point.
        }
    }
}
