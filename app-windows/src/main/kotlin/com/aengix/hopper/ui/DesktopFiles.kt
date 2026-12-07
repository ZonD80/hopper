package com.aengix.hopper.ui

import com.aengix.hopper.data.HopperConf
import com.aengix.hopper.vpn.VpnController
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

internal fun chooseImportFile(): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Import Hopper config"
        fileFilter = FileNameExtensionFilter("Hopper config or JSON", "hopperconf", "json", "txt")
        isAcceptAllFileFilterUsed = true
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFile?.takeIf { it.isFile }
}

internal fun chooseImageFile(): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Scan QR from image"
        fileFilter = FileNameExtensionFilter("Image", "png", "jpg", "jpeg", "bmp", "gif", "webp")
        isAcceptAllFileFilterUsed = true
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFile?.takeIf { it.isFile }
}

internal fun exportHopperConfToFolder(payload: HopperConf.Payload, password: String) {
    val bytes = HopperConf.encryptFile(payload, password)
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "Export to folder"
        approveButtonText = "Export here"
    }
    if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return
    val dir = chooser.selectedFile ?: return
    if (!dir.exists() && !dir.mkdirs()) error("Could not create that folder.")
    if (!dir.isDirectory) error("Choose a folder.")
    val file = File(dir, HopperConf.suggestedFileName(payload))
    file.writeBytes(bytes)
    JOptionPane.showMessageDialog(null, "Saved ${file.absolutePath}")
}

internal fun importExternalFile(vpn: VpnController, file: File) {
    val lower = file.name.lowercase()
    if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
        lower.endsWith(".bmp") || lower.endsWith(".gif") || lower.endsWith(".webp")
    ) {
        val text = QrImages.decode(file)
        if (text == null) vpn.setError("Could not read a QR code from ${file.name}.")
        else vpn.handleScannedQr(text)
        return
    }
    runCatching { vpn.offerHopperConfBytes(file.readBytes()) }
        .onFailure { vpn.setError(it.message ?: "Could not read ${file.name}.") }
}
