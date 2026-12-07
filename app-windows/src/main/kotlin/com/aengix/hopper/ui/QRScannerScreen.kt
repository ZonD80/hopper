package com.aengix.hopper.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.github.sarxos.webcam.Webcam
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QRScannerScreen(
    onDismiss: () -> Unit,
    onScan: (String) -> Unit,
) {
    var message by remember { mutableStateOf("Opening camera…") }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val scanned = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        val alive = AtomicBoolean(true)
        val worker = Thread {
            var webcam: Webcam? = null
            try {
                webcam = Webcam.getDefault()
                if (webcam == null) {
                    EventQueue.invokeLater {
                        message = "No camera found. Choose an image instead."
                    }
                    return@Thread
                }
                webcam.viewSizes.firstOrNull { it.width == 640 }?.let { webcam.viewSize = it }
                    ?: webcam.viewSizes.firstOrNull()?.let { webcam.viewSize = it }
                webcam.open()
                EventQueue.invokeLater { message = "Point the camera at a Hopper QR code." }
                while (alive.get() && !Thread.currentThread().isInterrupted && !scanned.get()) {
                    val image = webcam.image ?: continue
                    val text = QrImages.decode(image)
                    EventQueue.invokeLater {
                        frame = image.toComposeImageBitmap()
                        if (text != null && scanned.compareAndSet(false, true)) onScan(text)
                    }
                }
            } catch (_: Throwable) {
                EventQueue.invokeLater {
                    message = "Camera unavailable. Choose an image instead."
                }
            } finally {
                runCatching { webcam?.close() }
            }
        }
        worker.isDaemon = true
        worker.name = "hopper-qr"
        worker.start()
        onDispose {
            alive.set(false)
            worker.interrupt()
            runCatching { Webcam.getDefault()?.close() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scan QR") },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            frame?.let {
                Image(
                    bitmap = it,
                    contentDescription = "Camera preview",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .weight(1f),
                )
            }
            Button(
                onClick = {
                    val file = chooseImageFile() ?: return@Button
                    val text = QrImages.decode(file)
                    if (text != null && scanned.compareAndSet(false, true)) onScan(text)
                    else message = "Could not read a QR code from ${file.name}."
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                Text("Scan from image…")
            }
        }
    }
}
