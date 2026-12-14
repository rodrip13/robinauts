// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The pairing code, as the QR carries it.
 *
 * The rules: a QR of another shape is not a pairing code, and only HTTPS is
 * a deployment the phone may reach.
 */
class LinkPayloadTest {

    @Test
    fun `the code and the address are read`() {
        val payload = LinkPayload.parse("https://robinauts.example/#/link?v=1&c=ABC123")
        assertEquals("https://robinauts.example", payload!!.baseUrl)
        assertEquals("ABC123", payload.code)
    }

    @Test
    fun `a version that is not this one is not read`() {
        assertNull(LinkPayload.parse("https://robinauts.example/#/link?v=2&c=ABC123"))
    }

    @Test
    fun `a link without a version is read`() {
        val payload = LinkPayload.parse("https://robinauts.example/#/link?c=ABC123")
        assertEquals("ABC123", payload!!.code)
    }

    @Test
    fun `a link without a code is not read`() {
        assertNull(LinkPayload.parse("https://robinauts.example/#/link?v=1"))
    }

    @Test
    fun `a link of another path is not read`() {
        assertNull(LinkPayload.parse("https://robinauts.example/#/other?v=1&c=ABC123"))
    }

    @Test
    fun `an address that is not in the clear is not read`() {
        assertNull(LinkPayload.parse("http://robinauts.example/#/link?v=1&c=ABC123"))
    }

    @Test
    fun `something that is not a link at all is not read`() {
        for (text in listOf("", "hello", "https://robinauts.example/", "not a url")) {
            assertNull(text, LinkPayload.parse(text))
        }
    }

    @Test
    fun `an escaped code is read as it was written`() {
        val payload = LinkPayload.parse("https://robinauts.example/#/link?v=1&c=a%2Bb%20c")
        assertEquals("a+b c", payload!!.code)
    }

    @Test
    fun `the address keeps its own path`() {
        val payload = LinkPayload.parse("https://example.test/robinauts/#/link?v=1&c=ABC")
        assertEquals("https://example.test/robinauts", payload!!.baseUrl)
    }
}
