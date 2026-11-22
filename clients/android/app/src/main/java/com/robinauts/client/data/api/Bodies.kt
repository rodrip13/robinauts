// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.api

import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonObject

/**
 * A body of the API, read as an object.
 *
 * **An empty object when it is not one.** A body that is not JSON, or is JSON
 * but not an object, is a body this client has nothing to do with: the routes
 * it reads answer with an object, and anything else is a deployment in front
 * of it that says something else. Reading it as empty leaves the screen
 * saying what it knows — which is nothing — instead of crashing on it.
 */
internal fun readObject(text: String): JsonObject =
    (Json.parse(text) as? JsonObject) ?: JsonObject(emptyMap())
