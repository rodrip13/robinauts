// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.security

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.robinauts.client.domain.DeviceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Where the phone keeps the secret it was paired with.
 *
 * **This one needs a device.** The key lives in the Android Keystore, which
 * is the platform's own and not something a test on a machine can stand in
 * for — so this is an instrumented test, and it is here that the secret is
 * kept and read back.
 */
@RunWith(AndroidJUnit4::class)
class DeviceSecretStoreTest {

    private lateinit var store: DeviceSecretStore

    @Before
    fun setUp() {
        store = DeviceSecretStore(ApplicationProvider.getApplicationContext())
        store.clear()
    }

    @Test
    fun aSecretIsKeptAndReadBack() {
        store.write(DeviceSession(baseUrl = "https://robinauts.example", secret = "s3cret"))
        val read = store.read()
        assertEquals("https://robinauts.example", read?.baseUrl)
        assertEquals("s3cret", read?.secret)
    }

    @Test
    fun aPhoneThatIsNotPairedHasNoSession() {
        assertNull(store.read())
    }

    @Test
    fun aSessionThatIsGivenUpIsErased() {
        store.write(DeviceSession(baseUrl = "https://robinauts.example", secret = "s3cret"))
        store.clear()
        assertNull(store.read())
    }

    @Test
    fun aSecretIsNotKeptAsItIs() {
        store.write(DeviceSession(baseUrl = "https://robinauts.example", secret = "s3cret"))
        val preferences = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("com.robinauts.client.session", android.content.Context.MODE_PRIVATE)
        val written = preferences.all.values.joinToString(",")
        assertEquals(false, written.contains("s3cret"))
    }
}
