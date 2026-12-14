// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.ui.pairing

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.robinauts.client.R
import java.util.concurrent.Executors

/**
 * The camera that reads the pairing code.
 *
 * **The camera is asked for, and only for this.** The permission is the one
 * a feature needs (`clients/android/AGENTS.md`), the preview is bound to the
 * screen's own lifecycle, and the analyser stops as soon as the screen goes
 * away.
 *
 * **The code is read, not guessed.** One frame is decoded at a time, and the
 * first QR that decodes is handed upwards; a frame that decodes to nothing
 * is dropped, and the camera keeps looking.
 */
@Composable
fun QrScanner(
    onCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> allowed = granted }

    LaunchedEffect(Unit) {
        if (!allowed) launcher.launch(Manifest.permission.CAMERA)
    }

    if (!allowed) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.pairing_permission),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                Text(stringResource(R.string.pairing_permission_ask))
            }
        }
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    val reader = remember {
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                ),
            )
        }
    }
    var read by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth().height(280.dp)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                val previewView = PreviewView(context)
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { image ->
                        if (read) {
                            image.close()
                        } else {
                            val decoded = decoded(reader, image)
                            image.close()
                            if (decoded != null) {
                                read = true
                                onCode(decoded)
                            }
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }, ContextCompat.getMainExecutor(context))
                previewView
            },
        )
    }
}

/**
 * What that frame carries, or nothing.
 *
 * **The brightness of the frame is what is read.** A QR code is black on
 * white, and the decoder needs the luminance of the picture: the plane of
 * brightness the camera gives is copied out of the frame, row by row, and
 * nothing else of the picture is used.
 */
private fun decoded(reader: MultiFormatReader, image: ImageProxy): String? = try {
    val source = PlanarYUVLuminanceSource(
        luminance(image),
        image.width,
        image.height,
        0,
        0,
        image.width,
        image.height,
        false,
    )
    reader.decode(BinaryBitmap(HybridBinarizer(source))).text
} catch (_: Exception) {
    // A frame that holds no QR is a frame that is dropped.
    null
}

/**
 * The brightness of that frame, as one row after another.
 *
 * The camera's rows may be padded and its pixels may be spread out, so the
 * row is copied with the stride it came with and only the pixels of the
 * picture are kept.
 */
private fun luminance(image: ImageProxy): ByteArray {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val width = image.width
    val height = image.height
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val data = ByteArray(width * height)
    val row = ByteArray(rowStride)
    for (y in 0 until height) {
        val start = y * rowStride
        if (start >= buffer.limit()) break
        val length = minOf(rowStride, buffer.limit() - start)
        buffer.position(start)
        buffer.get(row, 0, length)
        var x = 0
        var at = 0
        while (x < width && at < length) {
            data[y * width + x] = row[at]
            at += pixelStride
            x += 1
        }
    }
    return data
}
