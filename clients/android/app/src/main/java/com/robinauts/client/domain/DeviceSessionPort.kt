// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.domain

/**
 * The phone's session with the deployment.
 *
 * A paired phone is a device session of the person who paired it: it holds
 * that person's roles, so it reaches the API under `/robinauts/api/` as that
 * person's browser does (`docs/architecture/device-pairing.md`).
 */
data class DeviceSession(
    /** Where the deployment is: the `public_url` the pairing QR carried. */
    val baseUrl: String,
    /** The secret the phone sends as a bearer. It never leaves the device. */
    val secret: String,
)

/**
 * How a phone gets, keeps and gives up its session.
 *
 * The port, and not the implementation: oneberth serves the pairing routes
 * (`/auth/pairings…` and `/auth/devices…`), and its contract is oneberth's
 * own. Keeping it behind this interface means the rest of the client never
 * has to know how a phone is paired (`docs/architecture/device-pairing.md`).
 */
interface DeviceSessionPort {
    /**
     * Pairs this phone with the person whose code that is.
     *
     * The secret that comes back is kept in the Android Keystore, and the
     * base URL with it: the phone reaches the deployment it was paired with,
     * and no other.
     */
    suspend fun pair(baseUrl: String, code: String): DeviceSession

    /** The session this phone has, if it has one. */
    suspend fun current(): DeviceSession?

    /** Gives the session up: the secret is erased and the phone is unpaired. */
    suspend fun forget()
}
