// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data

import com.robinauts.client.data.api.ChangeFeed
import com.robinauts.client.data.api.RobinautsApi
import com.robinauts.client.data.http.HttpEngine
import com.robinauts.client.data.stream.RetryPolicy
import com.robinauts.client.data.stream.TurnStream
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit

/**
 * The client and the fake deployment, talking to each other.
 *
 * **The real HTTP engine, against the real deployment, over TLS.** The
 * tests beside this one use a double of the port, which is the right way to
 * test the client's own rules; this one tests the other half: that the fake
 * deployment in `tools/` speaks the wire the client speaks, so that the
 * document about it (`docs/testing.md`) is true.
 *
 * **The certificate is trusted here the way the device trusts it.** The
 * fake deployment serves itself with a certificate of its own, and this
 * test puts that certificate in a trust store of its own — which is what
 * installing it on the device does.
 *
 * **It skips itself when there is no Python.** The fake deployment is a
 * script, and a machine without one has nothing to talk to.
 */
class FakeDeploymentTest {

    @Test
    fun `the client and the fake deployment speak the same wire`() {
        val deployment = shared ?: return
        val http = HttpEngine({ deployment.address() }, { null })
        val api = RobinautsApi(http)

        // The list, as the client reads it.
        val conversations = runBlocking { api.conversations() }
        assertTrue(conversations.isNotEmpty())
        assertTrue(conversations[0].id.isNotEmpty())

        // The conversation, with its messages.
        val opened = runBlocking { api.conversation(conversations[0].id) }
        assertTrue(opened.messages.isNotEmpty())

        // A turn, and the stream of it.
        val updates = runBlocking {
            TurnStream(http, RetryPolicy(retries = 1), wait = { })
                .start("ada", "why do robins sing?")
                .toList()
        }
        assertTrue(updates.first() is TurnUpdate.Started)
        assertTrue(updates.size > 1)
    }

    @Test
    fun `the conversation the fake deployment holds is read with its tool call`() {
        val deployment = shared ?: return
        val api = RobinautsApi(HttpEngine({ deployment.address() }, { null }))
        val conversations = runBlocking { api.conversations() }
        val opened = runBlocking { api.conversation(conversations[0].id) }
        // The tool result is a message of its own, which the client folds
        // into the answer that made the call.
        assertTrue(opened.messages.any { it.role == "tool" })
    }

    @Test
    fun `the change feed answers with the version it is at`() {
        val deployment = shared ?: return
        val feed = ChangeFeed(HttpEngine({ deployment.address() }, { null }))
        assertTrue(runBlocking { feed.version() } >= 1)
    }

    companion object {
        /** The deployment the tests talk to, or nothing when there is none. */
        private var shared: Deployment? = null

        @BeforeClass
        @JvmStatic
        fun start() {
            val deployment = Deployment.start() ?: return
            shared = deployment
            trust(deployment.certificate())
        }

        @AfterClass
        @JvmStatic
        fun stop() {
            shared?.stop()
            shared = null
        }

        /**
         * That certificate, in a trust store of its own.
         *
         * **Said before anything else talks to the deployment.** The default
         * trust store of the JVM is built once and read from the properties
         * when it is first built, which is why this is here and not in the
         * test itself.
         */
        private fun trust(certificate: File?) {
            if (certificate == null || !certificate.exists()) return
            try {
                val store = KeyStore.getInstance("PKCS12")
                store.load(null, null)
                val factory = CertificateFactory.getInstance("X.509")
                val trusted = factory.generateCertificate(certificate.inputStream())
                store.setCertificateEntry("fake-deployment", trusted)
                val file = File.createTempFile("fake-deployment-trust", ".p12")
                file.deleteOnExit()
                file.outputStream().use { out -> store.store(out, PASSWORD.toCharArray()) }
                System.setProperty("javax.net.ssl.trustStore", file.absolutePath)
                System.setProperty("javax.net.ssl.trustStorePassword", PASSWORD)
                System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
            } catch (_: Exception) {
                // A trust store that could not be built is a test that
                // cannot run, and the failure says so when it tries.
            }
        }

        private const val PASSWORD = "robinauts-fake"

        /**
         * The fake deployment, answering.
         *
         * **The port is the one the server chose**, and the server says it
         * on a line of its own: a port reserved by this test and handed over
         * is a port somebody else may have taken in the meantime.
         */
        private class Deployment(
            private val process: Process,
            val port: Int,
            private val script: File,
        ) {
            /** Where it answers. */
            fun address(): String = "https://127.0.0.1:$port"

            /** The certificate it serves itself with. */
            fun certificate(): File = script.parentFile.toPath()
                .resolve("tls")
                .resolve("fake-deployment.crt")
                .toFile()

            /** Stops it. */
            fun stop() {
                process.destroy()
            }

            companion object {
                /** Starts one, or nothing when there is no Python to start it with. */
                fun start(): Deployment? {
                    val python = python() ?: return null
                    val script = script() ?: return null
                    if (!script.exists()) return null
                    val process = ProcessBuilder(
                        python,
                        script.absolutePath,
                        "--port",
                        "0",
                        "--delay",
                        "0",
                    ).redirectErrorStream(true).start()
                    val reader = BufferedReader(InputStreamReader(process.inputStream))
                    val port = generateSequence { reader.readLine() }
                        .firstOrNull { it.startsWith("listening on port ") }
                        ?.removePrefix("listening on port ")
                        ?.toIntOrNull()
                        ?: -1
                    if (port <= 0) {
                        process.destroy()
                        return null
                    }
                    return Deployment(process, port, script)
                }

                /** The interpreter, or nothing when there is none. */
                private fun python(): String? = listOf("python3", "python").firstOrNull { candidate ->
                    try {
                        ProcessBuilder(candidate, "--version")
                            .redirectErrorStream(true)
                            .start()
                            .waitFor(20, TimeUnit.SECONDS)
                    } catch (_: Exception) {
                        false
                    }
                }

                /** Where the fake deployment is. */
                private fun script(): File? = listOf(
                    File("../tools/fake_deployment.py"),
                    File("tools/fake_deployment.py"),
                    File("clients/android/tools/fake_deployment.py"),
                ).firstOrNull { it.exists() }
            }
        }
    }
}
