// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core

/**
 * Why a call did not work, as one shape for the whole client.
 *
 * The distinction that matters is between **a refusal** and **a connection
 * that went**: a refusal is the backend's answer and asking again asks the
 * same question and gets the same answer, while a connection that went is
 * worth another try. Everything else is a sentence for a person.
 */
sealed interface Failure {
    /** The backend refused: [status], the code it named, and its sentence. */
    data class Refused(val status: Int, val code: String, val detail: String) : Failure

    /** There is no session: the phone has not been paired, or it was ended. */
    data class NotConnected(val detail: String) : Failure

    /** The stream could not be picked up again. */
    data class StreamLost(val detail: String) : Failure

    /** The stream sent a block past the bound it is read with. */
    data class StreamOverflow(val detail: String) : Failure

    /** The request did not arrive. */
    data class Network(val detail: String) : Failure
}
