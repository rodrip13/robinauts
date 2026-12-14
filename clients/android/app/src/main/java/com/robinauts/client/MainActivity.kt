// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

/**
 * The one screen of the phone.
 *
 * It draws the app and nothing else: what is on it is decided by the
 * container, which holds the session, and the session decides whether the
 * pairing screen or the conversations are shown.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as RobinautsApplication).container
        setContent {
            RobinautsApp(container)
        }
    }
}
