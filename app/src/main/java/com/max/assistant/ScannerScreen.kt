package com.max.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import kotlinx.coroutines.launch

@Composable
fun ScannerScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val brain = remember { GeminiBrain(ctx.applicationContext) }

    var activeRecord by remember { mutableStateOf<ScannerManager.ScanRecord?>(null) }
    var editedText by remember { mutableStateOf("") }
    var aiSummary by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(ScannerManager.loadScanHistory(ctx)) }
    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }

    fun processImageUri(uri: android.net.Uri) {
        isBusy = true
        errorMsg = null
        statusMsg = "Running ML Kit Latin + Devanagari OCR…"
        scope.launch {
            val res = ScannerManager.recognizeFromUri(ctx, uri, preferDevanagari = true)
            isBusy = false
            when (res) {
                is ScannerManager.OcrResult.Recognized -> {
                    activeRecord = res.record
                    editedText = res.record.extractedText
                    aiSummary = res.record.aiSummary
                    history = ScannerManager.loadScanHistory(ctx)
                    statusMsg = "Text extracted (${res.record.extractedText.length} chars)."
                }
                is ScannerManager.OcrResult.Empty -> {
                    statusMsg = res.message
                }
                is ScannerManager.OcrResult.Error -> {
                    errorMsg = res.message
                    statusMsg = null
                }
            }
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            processImageUri(uri)
        } else {
            statusMsg = "Camera capture cancelled."
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val (uri, _) = ScannerManager.createCameraCaptureUri(ctx)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } else {
            errorMsg = "Camera permission denied. You can still scan using the Photo Picker button."
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) processImageUri(uri)
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null && editedText.isNotBlank()) {
            val ok = ScannerManager.exportTextToUri(ctx, editedText, uri)
            statusMsg = if (ok) "Exported .txt file." else "Failed to export .txt."
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("scanner_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp).testTag("scanner_back")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Scanner & Camera OCR",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Google ML Kit (Hindi + English) · Zero Storage Permission",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaxPrimary
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        val (uri, _) = ScannerManager.createCameraCaptureUri(ctx)
                        pendingCameraUri = uri
                        takePictureLauncher.launch(uri)
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("scanner_camera_button")
            ) {
                Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Camera Scan")
            }

            OutlinedButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("scanner_gallery_button")
            ) {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Pick Photo")
            }
        }

        if (isBusy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(statusMsg ?: "Processing…", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            statusMsg?.let { msg ->
                Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(10.dp))
                }
            }
        }

        errorMsg?.let { err ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(10.dp))
            }
        }

        activeRecord?.let { rec ->
            val bmp = remember(rec.imagePath) {
                runCatching { BitmapFactory.decodeFile(rec.imagePath) }.getOrNull()
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Scanned document preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
            }
        }

        OutlinedTextField(
            value = editedText,
            onValueChange = { editedText = it },
            label = { Text("Recognized Text (Editable)") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).testTag("scanner_text_field"),
            maxLines = 8
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("MAX OCR", editedText))
                    statusMsg = "Copied extracted text to clipboard."
                },
                enabled = editedText.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy")
            }

            OutlinedButton(
                onClick = { exportTxtLauncher.launch("max_scan_${System.currentTimeMillis()}.txt") },
                enabled = editedText.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(".TXT Export")
            }

            OutlinedButton(
                onClick = {
                    val rec = (activeRecord ?: ScannerManager.ScanRecord(
                        title = editedText.lineSequence().firstOrNull()?.take(36) ?: "Manual Scan Note",
                        imagePath = "",
                        extractedText = editedText
                    )).copy(extractedText = editedText, aiSummary = aiSummary)
                    ScannerManager.saveScanRecord(ctx, rec)
                    activeRecord = rec
                    history = ScannerManager.loadScanHistory(ctx)
                    statusMsg = "Scan saved to history."
                },
                enabled = editedText.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("scanner_save_button")
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save")
            }
        }

        Button(
            onClick = {
                isBusy = true
                errorMsg = null
                scope.launch {
                    val res = brain.generateStudioText(
                        "Summarize this scanned document clearly in concise bullet points in the document's language:\n\n$editedText"
                    )
                    isBusy = false
                    when (res) {
                        is GeminiBrain.Result.Success -> {
                            aiSummary = res.reply
                            activeRecord?.let { rec ->
                                val updated = rec.copy(extractedText = editedText, aiSummary = res.reply)
                                ScannerManager.saveScanRecord(ctx, updated)
                                activeRecord = updated
                                history = ScannerManager.loadScanHistory(ctx)
                            }
                        }
                        is GeminiBrain.Result.Error -> errorMsg = res.message
                    }
                }
            },
            enabled = editedText.isNotBlank() && !isBusy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("scanner_summarize_button")
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Summarize with Gemini AI")
        }

        if (aiSummary.isNotBlank()) {
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Gemini AI Summary", style = MaterialTheme.typography.titleSmall, color = MaxPrimary)
                    Text(aiSummary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text(
            text = "Scan History (${history.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaxSecondary
        )
        history.forEach { item ->
            Surface(
                color = MaxSurface,
                shape = RoundedCornerShape(14.dp),
                onClick = {
                    activeRecord = item
                    editedText = item.extractedText
                    aiSummary = item.aiSummary
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(item.extractedText, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                    IconButton(
                        onClick = {
                            ScannerManager.deleteScanRecord(ctx, item.id)
                            history = ScannerManager.loadScanHistory(ctx)
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete scan")
                    }
                }
            }
        }
    }
}
