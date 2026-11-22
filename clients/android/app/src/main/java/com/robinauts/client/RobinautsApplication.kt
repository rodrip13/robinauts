// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client

import android.app.Application

/**
 * The application, and the parts of the app it holds.
 *
 * **The container is built once, here.** It lives as long as the process
 * does, so the session it holds is the session the phone has for as long as
 * the app is open — and a phone that is unpaired and paired again keeps the
 * same container, which is what makes the change of session something the
 * screens read rather than something they rebuild.
 */
class RobinautsApplication : Application() {

    /** The parts of the app, and how they are put together. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
