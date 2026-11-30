package com.example.myapplication.frontEnd.screens.campsiteViews

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.myapplication.backEnd.features.qr.QrCodeEncoder
import com.example.myapplication.features.campsite.CampsiteQrLink
import com.google.zxing.common.BitMatrix

/**
 * Renders the shareable campsite QR code locally for US 02.02.01.
 *
 * [ScanCampsiteButton] opens details from that code.
 *
 * Claude (Anthropic) assisted with implementing the campsite QR display in November 2026.
 *
 * @param campsiteName The campsite's name, which is also its document ID.
 */
@Composable
fun CampsiteQrCode(campsiteName: String, modifier: Modifier = Modifier) {
    val image = remember(campsiteName) {
        runCatching {
            QrCodeEncoder.encode(CampsiteQrLink.forCampsite(campsiteName)).toImageBitmap()
        }.getOrNull()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .testTag("campsiteQrSection")
    ) {
        Text("Campsite QR code", fontWeight = FontWeight.Bold)
        Text(
            text = "Scan this code from the dashboard to open this campsite.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(8.dp))

        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "QR code for $campsiteName",
                modifier = Modifier
                    .size(220.dp)
                    // White behind the code so it still scans in dark mode
                    .background(Color.White)
                    .testTag("campsiteQrCode")
            )
        } else {
            Text("QR code unavailable.", modifier = Modifier.testTag("campsiteQrUnavailable"))
        }
    }
}

/**
 * Converts a QR grid to an opaque black-and-white bitmap for Compose.
 *
 * @receiver Encoded QR modules with any margin already included.
 */
private fun BitMatrix.toImageBitmap(): ImageBitmap {
    val black = android.graphics.Color.BLACK
    val white = android.graphics.Color.WHITE
    val pixels = IntArray(width * height) { index ->
        if (get(index % width, index / width)) black else white
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}