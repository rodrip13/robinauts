// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.json

/** A document that is not JSON, or that is JSON this build cannot read. */
class JsonException(message: String) : Exception(message)

/**
 * The reading and the writing of JSON.
 *
 * **What it refuses.** A document that is malformed is refused whole: the
 * reader never returns half an object, because half an object is a thing that
 * looks like an answer and is not one. A document that is well formed but
 * carries a field nobody here knows is **not** refused: the field is ignored,
 * which is what lets a client older than its deployment carry on.
 *
 * The reader is a plain recursive descent over the characters, with no
 * dependency and no reflection.
 */
object Json {

    /** The value that document holds, or a failure that says why it holds none. */
    fun parse(text: String): JsonValue = Reader(text).readDocument()

    /** That value as compact JSON. */
    fun write(value: JsonValue): String {
        val out = StringBuilder()
        writeValue(value, out)
        return out.toString()
    }

    private fun writeValue(value: JsonValue, out: StringBuilder) {
        when (value) {
            is JsonNull -> out.append("null")
            is JsonBoolean -> out.append(if (value.value) "true" else "false")
            is JsonNumber -> out.append(number(value.value))
            is JsonString -> writeString(value.value, out)
            is JsonArray -> {
                out.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    writeValue(item, out)
                }
                out.append(']')
            }
            is JsonObject -> {
                out.append('{')
                var first = true
                for ((name, item) in value.entries) {
                    if (!first) out.append(',')
                    first = false
                    writeString(name, out)
                    out.append(':')
                    writeValue(item, out)
                }
                out.append('}')
            }
        }
    }

    /** A number as JSON writes it: whole numbers without a fraction. */
    private fun number(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "null"
        if (value == Math.floor(value) && Math.abs(value) < 1e15) {
            return value.toLong().toString()
        }
        return value.toString()
    }

    private fun writeString(value: String, out: StringBuilder) {
        out.append('"')
        for (character in value) {
            when (character) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else ->
                    if (character < ' ') {
                        out.append("\\u")
                        out.append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(character)
                    }
            }
        }
        out.append('"')
    }
}

/**
 * The reader: a cursor over the characters of one document.
 *
 * Every failure says where it happened, because a body that is not JSON is
 * either a bug of ours or something in front of the deployment, and the two
 * are told apart by the place.
 */
private class Reader(private val text: String) {
    private var at = 0

    fun readDocument(): JsonValue {
        skipWhitespace()
        val value = readValue()
        skipWhitespace()
        if (at != text.length) fail("there is more after the value")
        return value
    }

    private fun readValue(): JsonValue {
        if (at >= text.length) fail("the value is missing")
        return when (val character = text[at]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> JsonString(readString())
            't' -> readLiteral("true", JsonBoolean(true))
            'f' -> readLiteral("false", JsonBoolean(false))
            'n' -> readLiteral("null", JsonNull)
            else ->
                if (character == '-' || character in '0'..'9') {
                    readNumber()
                } else {
                    fail("a value cannot start with '$character'")
                }
        }
    }

    private fun readObject(): JsonObject {
        expect('{')
        val entries = LinkedHashMap<String, JsonValue>()
        skipWhitespace()
        if (peek() == '}') {
            at += 1
            return JsonObject(entries)
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') fail("a name must be a string")
            val name = readString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            entries[name] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> at += 1
                '}' -> {
                    at += 1
                    return JsonObject(entries)
                }
                else -> fail("an object holds names and values")
            }
        }
    }

    private fun readArray(): JsonArray {
        expect('[')
        val items = mutableListOf<JsonValue>()
        skipWhitespace()
        if (peek() == ']') {
            at += 1
            return JsonArray(items)
        }
        while (true) {
            skipWhitespace()
            items += readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> at += 1
                ']' -> {
                    at += 1
                    return JsonArray(items)
                }
                else -> fail("an array holds values")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            if (at >= text.length) fail("a string is not closed")
            when (val character = text[at]) {
                '"' -> {
                    at += 1
                    return out.toString()
                }
                '\\' -> {
                    at += 1
                    out.append(readEscape())
                }
                else -> {
                    if (character < ' ') fail("a string holds no control character")
                    out.append(character)
                    at += 1
                }
            }
        }
    }

    private fun readEscape(): Char {
        if (at >= text.length) fail("an escape is not finished")
        val character = text[at]
        at += 1
        return when (character) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (at + 4 > text.length) fail("an escape is not finished")
                val digits = text.substring(at, at + 4)
                at += 4
                val code = digits.toIntOrNull(16) ?: fail("an escape holds no code")
                code.toChar()
            }
            else -> fail("an escape cannot be '$character'")
        }
    }

    private fun readNumber(): JsonNumber {
        val start = at
        if (peek() == '-') at += 1
        while (at < text.length && text[at] in '0'..'9') at += 1
        if (at < text.length && text[at] == '.') {
            at += 1
            while (at < text.length && text[at] in '0'..'9') at += 1
        }
        if (at < text.length && (text[at] == 'e' || text[at] == 'E')) {
            at += 1
            if (at < text.length && (text[at] == '+' || text[at] == '-')) at += 1
            while (at < text.length && text[at] in '0'..'9') at += 1
        }
        val digits = text.substring(start, at)
        val value = digits.toDoubleOrNull() ?: fail("a number cannot be '$digits'")
        return JsonNumber(value)
    }

    private fun readLiteral(literal: String, value: JsonValue): JsonValue {
        if (!text.startsWith(literal, at)) fail("a value cannot be here")
        at += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (at < text.length && text[at].isJsonWhitespace()) at += 1
    }

    private fun peek(): Char? = if (at < text.length) text[at] else null

    private fun expect(character: Char) {
        if (at >= text.length || text[at] != character) fail("'$character' is missing")
        at += 1
    }

    private fun fail(reason: String): Nothing {
        throw JsonException("the document is not JSON: $reason, at $at")
    }
}

/** The four characters JSON calls whitespace. */
private fun Char.isJsonWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\n' || this == '\r'
