// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The reading and the writing of JSON.
 *
 * The rules that matter to the client: a malformed document is refused
 * whole, a field nobody knows is carried rather than refused, and the
 * writing is compact.
 */
class JsonTest {

    @Test
    fun `an object is read with the values it holds`() {
        val read = Json.parse("""{"a":1,"b":"two","c":true,"d":null,"e":[1,2]}""") as JsonObject
        assertEquals(1.0, read.optInt("a")!!.toDouble(), 0.0)
        assertEquals("two", read.optString("b"))
        assertEquals(true, read.optBool("c"))
        assertNull(read["d"] as? JsonString)
        assertEquals(2, read.optArray("e")!!.items.size)
    }

    @Test
    fun `a field nobody knows is carried and ignored`() {
        val read = Json.parse("""{"known":"yes","unknown":{"deep":[1]}}""") as JsonObject
        assertEquals("yes", read.optString("known"))
        assertEquals(1, (read["unknown"] as JsonObject).optArray("deep")!!.items.size)
    }

    @Test
    fun `a malformed document is refused whole`() {
        for (malformed in listOf("{", """{"a":}""", """{"a":1,}""", "not json", """{"a":1}x""")) {
            try {
                Json.parse(malformed)
                fail("the document was read: $malformed")
            } catch (_: JsonException) {
                // The refusal is the point.
            }
        }
    }

    @Test
    fun `the writing is compact and keeps the order`() {
        val written = Json.write(
            JsonObject(
                linkedMapOf(
                    "z" to JsonString("one"),
                    "a" to JsonNumber(2.0),
                    "b" to JsonArray(listOf(JsonBoolean(true), JsonNull)),
                ),
            ),
        )
        assertEquals("""{"z":"one","a":2,"b":[true,null]}""", written)
    }

    @Test
    fun `a whole number is written without a fraction`() {
        assertEquals("3", Json.write(JsonNumber(3.0)))
        assertEquals("3.5", Json.write(JsonNumber(3.5)))
    }

    @Test
    fun `the characters a string may not hold are escaped`() {
        val written = Json.write(JsonString("a\"b\\c\nd\te"))
        assertEquals("\"a\\\"b\\\\c\\nd\\te\"", written)
    }

    @Test
    fun `an escape is read back`() {
        val read = Json.parse("\"aA\\n\\\"\"") as JsonString
        assertEquals("aA\n\"", read.value)
    }

    @Test
    fun `a control character in a string is refused`() {
        try {
            Json.parse("\"a\u0001b\"")
            fail("the document was read")
        } catch (_: JsonException) {
            // The refusal is the point.
        }
    }

    @Test
    fun `what is read is what is written`() {
        val text = """{"a":[1,{"b":"c"}],"d":true,"e":null,"f":1.25}"""
        val written = Json.write(Json.parse(text))
        assertEquals(text, written)
    }

    @Test
    fun `an empty object is read`() {
        val read = Json.parse("{}") as JsonObject
        assertTrue(read.entries.isEmpty())
    }
}
