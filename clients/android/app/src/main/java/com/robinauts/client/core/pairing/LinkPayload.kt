// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.pairing

import java.net.URI
import java.net.URLDecoder

/**
 * The pairing code, as the QR carries it.
 *
 * The QR holds `{public_url}/#/link?v=1&c=<code>` — the address of the
 * deployment, and the code that pairs this phone with the person who is at
 * it (`docs/architecture/device-pairing.md`).
 *
 * **What it does not accept, it says nothing about.** A QR that is not this
 * shape is not a pairing code, and a phone that reads one has to be able to
 * say so rather than guess what it was meant to be.
 *
 * **Only HTTPS.** The deployment is reached over a connection the phone
 * refuses to make in the clear (`usesCleartextTraffic` is off, and a secret
 * that travels in the clear is a secret that is not one), so a code that
 * names another scheme is not a code this build pairs with.
 */
data class LinkPayload(
    /** Where the deployment is: the `public_url` the code carried. */
    val baseUrl: String,
    /** The code that pairs this phone. */
    val code: String,
) {
    companion object {
        /** The version of the link this build understands. */
        const val VERSION = "1"

        /** The path of the link, after the address. */
        const val PATH = "/link"

        /**
         * That QR's payload, or nothing when it is not one.
         *
         * The address is the part before the `#`, and the code is the `c` of
         * the fragment's query. The version is read and checked: a link of
         * another version is a link of a shape this build does not know.
         */
        fun parse(text: String): LinkPayload? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            val hash = trimmed.indexOf('#')
            if (hash < 0) return null
            val base = trimmed.substring(0, hash).trim()
            val fragment = trimmed.substring(hash + 1)
            val question = fragment.indexOf('?')
            if (question < 0) return null
            if (fragment.substring(0, question).trim() != PATH) return null
            val query = fragment.substring(question + 1)
            val parameters = query.split('&')
                .mapNotNull { part ->
                    val name = part.substringBefore('=')
                    val value = part.substringAfter('=', "")
                    if (name.isEmpty()) null else name to value
                }
                .toMap()
            val version = parameters["v"]
            if (version != null && version != VERSION) return null
            val code = parameters["c"]?.let { decoded(it) }?.takeIf { it.isNotEmpty() }
                ?: return null
            val address = base.trimEnd('/')
            if (!isHttps(address)) return null
            return LinkPayload(baseUrl = address, code = code)
        }

        /** That value, as it was written. */
        private fun decoded(value: String): String = try {
            URLDecoder.decode(value, Charsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }

        /** Whether that is an address the phone may reach. */
        private fun isHttps(address: String): Boolean = try {
            val uri = URI(address)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }
}
