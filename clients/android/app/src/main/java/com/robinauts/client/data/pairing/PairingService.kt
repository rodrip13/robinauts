// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.pairing

import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.json.JsonString
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.data.http.HttpEngine
import com.robinauts.client.data.security.DeviceSecretStore
import com.robinauts.client.domain.DeviceSession
import com.robinauts.client.domain.DeviceSessionPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pairing a phone, over oneberth's routes.
 *
 * **Oneberth's contract, not Robinauts'.** The routes that serve a device
 * pairing are oneberth's, and its spec is the one that says what they
 * answer (`docs/architecture/device-pairing.md`). What this build knows of
 * that contract is written here, in one place, so that the rest of the
 * client never has to know how a phone is paired — and so that there is
 * exactly one file to correct when the contract is confirmed.
 *
 * What is written here:
 *
 * - the code is sent to `POST {public_url}/auth/pairings`, as
 *   `{"code": <code>}`;
 * - the answer holds the secret, under `secret`, `device_secret` or `token`:
 *   all three are read, because which one it is has not been confirmed;
 * - the secret is kept in the Android Keystore, and the address of the
 *   deployment with it, so that the phone reaches that deployment and no
 *   other;
 * - the session is checked with `GET {public_url}/auth/session`, which the
 *   phone reaches with the secret as a bearer, as oneberth says.
 */
class PairingService(
    private val store: DeviceSecretStore,
) : DeviceSessionPort {

    override suspend fun pair(baseUrl: String, code: String): DeviceSession =
        withContext(Dispatchers.IO) {
            val engine = HttpEngine({ baseUrl }, bearer = { null })
            val body = JsonObject(mapOf("code" to JsonString(code)))
            val response = engine.post(PAIRINGS, body)
            val read = Json.parse(response.body) as? JsonObject
            val secret = read?.optString("secret")
                ?: read?.optString("device_secret")
                ?: read?.optString("token")
                ?: throw ApiError(
                    response.status,
                    "pairing_refused",
                    "the pairing did not return a secret.",
                )
            val session = DeviceSession(baseUrl = baseUrl, secret = secret)
            store.write(session)
            session
        }

    override suspend fun current(): DeviceSession? = withContext(Dispatchers.IO) {
        val session = store.read() ?: return@withContext null
        val engine = HttpEngine({ session.baseUrl }, bearer = { session.secret })
        try {
            engine.get(SESSION)
            session
        } catch (refused: ApiError) {
            // **A session the server does not know is not a session.** It was
            // ended on the other side — the operator's `robinauts devices
            // end` — and the phone must not keep talking with a secret the
            // server has forgotten.
            if (refused.status == 401 || refused.status == 403) {
                store.clear()
                null
            } else {
                throw refused
            }
        }
    }

    override suspend fun forget() = withContext(Dispatchers.IO) { store.clear() }

    private companion object {
        const val PAIRINGS = "/auth/pairings"
        const val SESSION = "/auth/session"
    }
}
