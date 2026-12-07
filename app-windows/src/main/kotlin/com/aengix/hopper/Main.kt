package com.aengix.hopper

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.aengix.hopper.model.HopConstants
import com.aengix.hopper.ui.HopperNavHost
import com.aengix.hopper.ui.importExternalFile
import com.aengix.hopper.vpn.VpnController
import java.io.File
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    val startupFiles = args.map { File(it) }.filter { it.isFile }
    val vpn = VpnController()

    application {
        Window(
            onCloseRequest = {
                vpn.dispose()
                exitApplication()
            },
            title = HopConstants.INSTALLED_APP_NAME,
            state = rememberWindowState(width = 520.dp, height = 900.dp),
        ) {
            LaunchedEffect(window) {
                vpn.readTunnelErrorIfNeeded()
                runCatching {
                    val icon = Thread.currentThread().contextClassLoader.getResourceAsStream("app-icon.png")
                    if (icon != null) window.iconImage = ImageIO.read(icon)
                }
                startupFiles.forEach { importExternalFile(vpn, it) }
            }

            MaterialTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    HopperNavHost(
                        vpn = vpn,
                        onRequestVpnConnect = { restart -> vpn.connect(restart) },
                        onRequestCameraPermission = { granted -> granted() },
                    )
                }
            }
        }
    }
}
