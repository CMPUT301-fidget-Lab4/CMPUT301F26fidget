package com.example.myapplication.frontEnd.screens.campsiteViews

import android.app.Activity
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.myapplication.R
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/** Displays the campsite scanner with a navigation header above the camera preview. */
class CampsiteScannerActivity : CaptureActivity() {
    override fun initializeContent(): DecoratedBarcodeView {
        WindowCompat.enableEdgeToEdge(window)
        setContentView(R.layout.activity_campsite_scanner)

        val scanner = findViewById<View>(R.id.campsite_scan_screen)
        WindowCompat.getInsetsController(window, scanner).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(scanner) { view, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(
                left = safeArea.left,
                top = safeArea.top,
                right = safeArea.right,
                bottom = safeArea.bottom
            )
            WindowInsetsCompat.CONSUMED
        }

        findViewById<View>(R.id.campsite_scan_back).setOnClickListener {
            setResult(Activity.RESULT_CANCELED)
            finish()
        }

        return findViewById(R.id.campsite_scan_preview)
    }
}
