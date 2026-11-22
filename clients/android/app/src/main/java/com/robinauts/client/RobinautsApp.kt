// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.robinauts.client.ui.navigation.LoadingScreen
import com.robinauts.client.ui.navigation.RobinautsNavHost
import com.robinauts.client.ui.pairing.PairingScreen
import com.robinauts.client.ui.pairing.PairingViewModel
import com.robinauts.client.ui.theme.RobinautsTheme

/**
 * The app.
 *
 * **A phone that is not paired shows the pairing screen, and one that is
 * shows the conversations.** That is the whole of the top level: whether
 * there is a session decides what is on the screen, and the session is the
 * one thing the container holds.
 *
 * **The session is restored when the app opens**, and the pairing screen is
 * not shown before that is known: a phone that was paired must not ask to
 * be paired again because it has not finished waking up.
 */
@Composable
fun RobinautsApp(container: AppContainer) {
    RobinautsTheme {
        val session by container.session.collectAsStateWithLifecycle()
        var restored by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            container.restore()
            restored = true
        }
        when {
            !restored -> LoadingScreen()
            session == null -> PairingRoute(container)
            else -> RobinautsNavHost(container)
        }
    }
}

/** The pairing screen, and the pairing behind it. */
@Composable
private fun PairingRoute(container: AppContainer) {
    val viewModel: PairingViewModel = viewModel(factory = container.pairing())
    val state by viewModel.state.collectAsStateWithLifecycle()
    PairingScreen(
        state = state,
        onScanned = viewModel::scanned,
        onCodeChange = viewModel::setCode,
        onBaseUrlChange = viewModel::setBaseUrl,
        onPair = viewModel::pair,
    )
}
