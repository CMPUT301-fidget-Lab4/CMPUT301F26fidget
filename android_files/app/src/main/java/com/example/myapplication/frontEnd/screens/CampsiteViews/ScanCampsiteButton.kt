package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.myapplication.features.campsite.CampsiteScanResult
import com.example.myapplication.features.campsite.resolveCampsiteScan
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.rememberLauncherForActivityResult

/**
 * Opens the ZXing camera scanner and resolves the result through [resolveCampsiteScan].
 *
 * A valid QR result calls [onCampsiteFound]. Invalid codes, denied camera permission, and
 * a failed optional campsite lookup produce a message under the button.
 *
 * Uses [ZXing Android Embedded 4.3.0](https://github.com/journeyapps/zxing-android-embedded/tree/v4.3.0#usage-with-scancontract)
 * by JourneyApps and the ZXing authors, released October 25, 2021, under the
 * [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
 *
 * Claude (Anthropic) assisted with integrating the scanner into the campsite flow in November 2026.
 *
 * @param onCampsiteFound Receives the campsite name in the validated code.
 * @param campsiteExists Optional catalog lookup. With the default, details handles missing records.
 */
@Composable
fun ScanCampsiteButton(
    onCampsiteFound: (String) -> Unit,
    modifier: Modifier = Modifier,
    campsiteExists: ((String) -> Boolean)? = null
) {
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val permissionDenied =
            result.originalIntent?.hasExtra(Intents.Scan.MISSING_CAMERA_PERMISSION) == true

        when (val outcome = resolveCampsiteScan(result.contents, campsiteExists, permissionDenied)) {
            CampsiteScanResult.Cancelled -> errorMessage = null
            CampsiteScanResult.CameraPermissionDenied ->
                errorMessage = "Camera permission is needed to scan QR codes."
            CampsiteScanResult.NotACampsiteCode ->
                errorMessage = "That QR code isn't a campsite code."
            is CampsiteScanResult.CampsiteMissing ->
                errorMessage = "That campsite no longer exists."
            is CampsiteScanResult.Found -> {
                errorMessage = null
                onCampsiteFound(outcome.campsiteName)
            }
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Button(
            onClick = {
                errorMessage = null
                launcher.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan a campsite QR code")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false)
                )
            },
            modifier = Modifier.testTag("scanCampsiteButton")
        ) {
            Text("Scan campsite QR code")
        }

        errorMessage?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("scanCampsiteError")
            )
        }
    }
}