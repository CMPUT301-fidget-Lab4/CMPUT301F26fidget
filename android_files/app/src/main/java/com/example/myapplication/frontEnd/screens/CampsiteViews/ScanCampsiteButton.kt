package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.example.myapplication.R
import com.example.myapplication.features.campsite.CampsiteScanResult
import com.example.myapplication.features.campsite.resolveCampsiteScan
import com.example.myapplication.frontEnd.theme.AppIcons
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * A button that scans a campsite's QR code and opens its details (US 01.12.01).
 *
 * Opens the campsite scanner, which asks for camera permission itself the first
 * time. A valid code calls [onCampsiteFound]; an invalid code, a missing campsite or
 * a refused camera permission shows an error message under the button.
 *
 * Deciding what a scan means is done by resolveCampsiteScan (a plain function with
 * unit tests); this composable only shows the button and the message.
 *
 * Citations:
 * - ZXing Android Embedded (JourneyApps), Apache License 2.0,
 *   https://github.com/journeyapps/zxing-android-embedded
 * - Written with help from Claude (Anthropic), November 2026.
 *
 * @param onCampsiteFound Called with the campsite name when a valid code is scanned.
 * @param campsiteExists Checks whether a campsite exists, or null to let the details
 * screen report a missing campsite.
 */
@Composable
fun ScanCampsiteButton(
    onCampsiteFound: (String) -> Unit,
    modifier: Modifier = Modifier,
    campsiteExists: ((String) -> Boolean)? = null
) {
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scanPrompt = stringResource(R.string.campsite_scan_prompt)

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
                        .setCaptureActivity(CampsiteScannerActivity::class.java)
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt(scanPrompt)
                        .setBeepEnabled(false)
                        .setOrientationLocked(false)
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("scanCampsiteButton")
        ) {
            Icon(
                AppIcons.QrCode,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.campsite_scan_title), textAlign = TextAlign.Center)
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
