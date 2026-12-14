// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The core knows nothing of the platform.
 *
 * **The core is the rules, and the rules are the same on every machine.**
 * A file of `core/` that imports `android.` or `androidx.` is a file that
 * can only be run on a phone, and then it cannot be run by the tests that
 * are the cheapest ones there are. This is the same rule the backend keeps
 * for its own core (`backend/tests/tooling/test_architecture.py`).
 */
class CoreHasNoAndroidTest {

    @Test
    fun `no file of the core imports the platform`() {
        val core = core()
        val offenders = core.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                file.readLines().any { line ->
                    val trimmed = line.trim()
                    trimmed.startsWith("import android.") || trimmed.startsWith("import androidx.")
                }
            }
            .map { it.name }
            .toList()
        assertTrue(
            "the core imports the platform: ${offenders.joinToString(", ")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `the core is there to be checked`() {
        assertTrue("the core was not found", core().walkTopDown().any { it.extension == "kt" })
    }

    /** Where the sources of the core are. */
    private fun core(): File {
        val candidates = listOf(
            File("src/main/java/com/robinauts/client/core"),
            File("app/src/main/java/com/robinauts/client/core"),
        )
        val found = candidates.firstOrNull { it.isDirectory }
        if (found == null) {
            fail("the sources of the core were not found, in ${candidates.map { it.path }}")
            error("the core was not found")
        }
        return found
    }
}
