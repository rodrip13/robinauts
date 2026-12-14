// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.robinauts.client.data.api.ChangeFeed
import com.robinauts.client.data.api.RobinautsApi
import com.robinauts.client.data.http.HttpEngine
import com.robinauts.client.data.pairing.PairingService
import com.robinauts.client.data.repository.RobinautsRepository
import com.robinauts.client.data.security.DeviceSecretStore
import com.robinauts.client.data.stream.TurnStream
import com.robinauts.client.domain.DeviceSession
import com.robinauts.client.domain.DeviceSessionPort
import com.robinauts.client.ui.chat.ChatViewModel
import com.robinauts.client.ui.conversations.ConversationsViewModel
import com.robinauts.client.ui.pairing.PairingViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The parts of the app, and how they are put together.
 *
 * **By hand, and that is the whole of it.** There is no framework here: the
 * container builds what the app is made of, once, and hands it to the
 * screens that need it. What it owns is the session — which deployment the
 * phone talks to, and with what secret — and everything that depends on it
 * is built over that one fact.
 *
 * **The engine reads the session when it makes a request.** A phone that is
 * paired, and a phone that is unpaired, are the same engine reading a
 * different session: nothing has to be rebuilt, and no call can be made
 * with an address that is not the one the phone is paired with.
 */
class AppContainer(context: Context) {

    private val store = DeviceSecretStore(context.applicationContext)

    private val pairingService: DeviceSessionPort = PairingService(store)

    /** The session this phone has, if it has one. */
    private val _session = MutableStateFlow<DeviceSession?>(null)
    val session: StateFlow<DeviceSession?> = _session.asStateFlow()

    private val engine = HttpEngine(
        baseUrl = { _session.value?.baseUrl ?: "" },
        bearer = { _session.value?.secret },
    )

    /** The conversations, over the wire. */
    val repository = RobinautsRepository(
        api = RobinautsApi(engine),
        stream = TurnStream(engine),
    )

    /** The change feed, which says when something changed somewhere. */
    val changes = ChangeFeed(engine)

    /** Pairing this phone with a person. */
    val pairing: DeviceSessionPort = pairingService

    /** The session that was kept, if there is one; it is checked. */
    suspend fun restore() {
        _session.value = pairingService.current()
    }

    /** This phone pairs with that deployment and that code. */
    suspend fun pair(baseUrl: String, code: String) {
        _session.value = pairingService.pair(baseUrl, code)
    }

    /** This phone gives the session up. */
    suspend fun forget() {
        pairingService.forget()
        _session.value = null
    }

    /** The list of conversations, and the factory that builds it. */
    fun conversations(): ViewModelProvider.Factory = viewModelFactory {
        initializer { ConversationsViewModel(repository, changes) }
    }

    /** The chat of a conversation, and the factory that builds it. */
    fun chat(conversationId: String?): ViewModelProvider.Factory = viewModelFactory {
        initializer { ChatViewModel(repository, repository, conversationId) }
    }

    /** The pairing screen, and the factory that builds it. */
    fun pairing(): ViewModelProvider.Factory = viewModelFactory {
        initializer { PairingViewModel(pairingService) }
    }
}
