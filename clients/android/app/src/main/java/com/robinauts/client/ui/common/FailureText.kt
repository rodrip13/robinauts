// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.robinauts.client.R
import com.robinauts.client.core.Failure
import com.robinauts.client.ui.chat.Notice

/**
 * Why something did not work, in the language the phone is in.
 *
 * The core keeps the sentences the backend writes; this is the sentence
 * this client writes about itself, and it is named rather than spelled out
 * so that the interface can say it in the phone's language.
 */
@Composable
fun Failure.text(): String = when (this) {
    is Failure.Refused -> stringResource(R.string.failure_refused, detail)
    is Failure.NotConnected -> stringResource(R.string.failure_not_connected)
    is Failure.StreamLost -> stringResource(R.string.failure_stream_lost)
    is Failure.StreamOverflow -> stringResource(R.string.failure_stream_overflow)
    is Failure.Network -> stringResource(R.string.failure_network)
}

/** What the person is told about what they just did. */
@Composable
fun Notice.text(): String = when (this) {
    Notice.OneAtATime -> stringResource(R.string.notice_one_at_a_time)
    Notice.StopDidNotArrive -> stringResource(R.string.notice_stop_did_not_arrive)
    Notice.NotSent -> stringResource(R.string.action_retry_read)
}
