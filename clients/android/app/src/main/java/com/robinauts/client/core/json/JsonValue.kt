// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.json

/**
 * The JSON this project reads and writes.
 *
 * The client speaks the wire of `docs/specs/wire.md`, which is JSON, and it
 * speaks it on its own: there is no serialization framework in the APK. What
 * the wire needs is a reader that **tolerates** what it does not know — a
 * deployment newer than the client sends fields this build has no case for,
 * and the answer to that is to carry on rather than to stop — and a writer
 * that is compact, because the bodies of a turn are small and are read on
 * every call.
 *
 * This file holds the values; `Json.kt` holds the reading and the writing.
 */
sealed interface JsonValue

/**
 * An object, as a map of names to values.
 *
 * The names are in the order they were read, so a body that is written back
 * keeps its shape.
 */
data class JsonObject(val entries: Map<String, JsonValue>) : JsonValue {
    /** The value under that name, or nothing when the name is not there. */
    operator fun get(key: String): JsonValue? = entries[key]

    /** The string under that name, or nothing when it is not a string. */
    fun optString(key: String): String? = (entries[key] as? JsonString)?.value

    /** The number under that name, or nothing when it is not a number. */
    fun optInt(key: String): Int? = (entries[key] as? JsonNumber)?.value?.toInt()

    /** The boolean under that name, or nothing when it is not a boolean. */
    fun optBool(key: String): Boolean? = (entries[key] as? JsonBoolean)?.value

    /** The array under that name, or nothing when it is not an array. */
    fun optArray(key: String): JsonArray? = entries[key] as? JsonArray

    /** The object under that name, or nothing when it is not an object. */
    fun optObject(key: String): JsonObject? = entries[key] as? JsonObject
}

/** An array, in the order it was read. */
data class JsonArray(val items: List<JsonValue>) : JsonValue

/** A string. */
data class JsonString(val value: String) : JsonValue

/**
 * A number.
 *
 * JSON has one number type and this has one too. What the wire carries is
 * whole numbers — positions, versions — and the rare fraction is read as the
 * double it is.
 */
data class JsonNumber(val value: Double) : JsonValue

/** A boolean. */
data class JsonBoolean(val value: Boolean) : JsonValue

/** The absence of a value. */
data object JsonNull : JsonValue
