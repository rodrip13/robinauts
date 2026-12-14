// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.robinauts.client.R

/**
 * Pairing the phone.
 *
 * **The camera first, the code by hand if it has to be.** The code is a
 * short piece of text that the web interface shows as a QR; a camera that
 * cannot be used — or a code that was copied rather than scanned — is still a
 * code, and both ways end in the same place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(
    state: PairingUiState,
    onScanned: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onPair: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.pairing_title)) })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.pairing_intro),
                style = MaterialTheme.typography.bodyLarge,
            )
            QrScanner(onCode = onScanned)
            Text(
                text = stringResource(R.string.pairing_manual),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.baseUrl,
                onValueChange = onBaseUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.pairing_address_hint)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = state.code,
                onValueChange = onCodeChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.pairing_code_hint)) },
                singleLine = true,
            )
            Button(
                onClick = onPair,
                enabled = !state.working && state.code.isNotBlank() && state.baseUrl.isNotBlank(),
            ) {
                Text(
                    if (state.working) {
                        stringResource(R.string.pairing_working)
                    } else {
                        stringResource(R.string.action_pair)
                    },
                )
            }
            state.failure?.let { failure ->
                Text(
                    text = stringResource(R.string.pairing_failed, failure),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
