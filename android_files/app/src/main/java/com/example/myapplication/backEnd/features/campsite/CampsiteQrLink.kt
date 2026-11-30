package com.example.myapplication.features.campsite

import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Encodes and decodes the campsite ID path in a campsite QR payload (US 02.02.01, US 01.12.01).
 *
 * For example, `fidget://campsite/Pine%20Ridge` identifies the document named `Pine Ridge`.
 * The scanner decodes the payload before passing the ID to [resolveCampsiteScan]. Existing
 * printed codes therefore rely on the continued use of the campsite name as its document ID.
 *
 * Claude (Anthropic) assisted with implementing QR payload encoding and decoding in November 2026.
 */
object CampsiteQrLink {

    /** Prefix that identifies the app-specific campsite QR format. */
    const val PREFIX = "fidget://campsite/"

    /**
     * The text to put in a campsite's QR code.
     *
     * @param campsiteName The campsite's name, which is also its document ID.
     * @return A UTF-8 URL-encoded campsite link.
     * @throws IllegalArgumentException if the name is blank or contains `/`.
     */
    fun forCampsite(campsiteName: String): String {
        require(campsiteName.isNotBlank() && '/' !in campsiteName) { "Invalid campsite name." }
        // URLEncoder writes spaces as "+"; use %20 so the text is a normal link
        return PREFIX + URLEncoder.encode(campsiteName, "UTF-8").replace("+", "%20")
    }

    /**
     * Reads the campsite name out of a scanned code.
     *
     * @param contents The scanned text, or null if nothing was scanned.
     * @return The campsite name, or null if the text isn't a campsite code.
     */
    fun campsiteNameFrom(contents: String?): String? {
        val text = contents?.trim() ?: return null
        if (!text.startsWith(PREFIX)) return null

        val encoded = text.removePrefix(PREFIX)
        if (encoded.isEmpty() || '/' in encoded) return null

        val name = try {
            URLDecoder.decode(encoded, "UTF-8")
        } catch (e: IllegalArgumentException) {
            return null   // badly formed %-escape
        } catch (e: UnsupportedEncodingException) {
            return null
        }

        return name.takeIf { it.isNotBlank() && '/' !in it }
    }
}

/** What happened when the user scanned (or tried to scan) a campsite code. */
sealed interface CampsiteScanResult {
    /** The user backed out without scanning anything. */
    data object Cancelled : CampsiteScanResult

    /** The camera couldn't be used because permission was refused. */
    data object CameraPermissionDenied : CampsiteScanResult

    /** Something was scanned, but it isn't a campsite code. */
    data object NotACampsiteCode : CampsiteScanResult

    /** A valid code whose campsite was absent from the supplied lookup. */
    data class CampsiteMissing(val campsiteName: String) : CampsiteScanResult

    /** A parsed campsite ID that passed the lookup, or was accepted without a lookup. */
    data class Found(val campsiteName: String) : CampsiteScanResult
}

/**
 * Decides what to do with a scan result.
 *
 * @param contents The scanned text, or null if nothing was scanned.
 * @param campsiteExists Checks whether a campsite with this name exists, or null to skip
 * the check (the details screen then shows its own "Campsite not found" message).
 * @param permissionDenied Whether the scanner reported denied camera permission when no payload was returned.
 * @return The scan outcome used to show feedback or open the campsite details.
 */
fun resolveCampsiteScan(
    contents: String?,
    campsiteExists: ((String) -> Boolean)?,
    permissionDenied: Boolean = false
): CampsiteScanResult {
    if (contents == null) {
        return if (permissionDenied) CampsiteScanResult.CameraPermissionDenied
        else CampsiteScanResult.Cancelled
    }

    val name = CampsiteQrLink.campsiteNameFrom(contents)
        ?: return CampsiteScanResult.NotACampsiteCode

    return if (campsiteExists != null && !campsiteExists(name)) {
        CampsiteScanResult.CampsiteMissing(name)
    } else {
        CampsiteScanResult.Found(name)
    }
}