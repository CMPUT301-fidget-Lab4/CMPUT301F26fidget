package com.example.myapplication.features.campsite

import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The text stored in a campsite's QR code, and how to read it back.
 *
 *
 * A code holds a link like "fidget://campsite/Pine%20Ridge". Campsite names are
 * unique (they are the campsites' document IDs), so every campsite gets a unique code.
 *
 * Plain Kotlin with no Android, Firebase or UI dependencies, so it can be unit-tested.
 *
 * Outstanding issue: codes contain the campsite name. If campsites move to generated
 * IDs, as the TA suggested, printed codes would need to be regenerated.
 *
 * Citation: written with help from Claude (Anthropic), November 2026.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 02.02.01 (system generates a unique QR code that links to the campsite details) | implements
 * US 01.12.01 (view campsite details by scanning the promotional QR code) | implements
 *
 */
object CampsiteQrLink {

    /** Every campsite code starts with this. */
    const val PREFIX = "fidget://campsite/"

    /**
     * The text to put in a campsite's QR code.
     *
     * @param campsiteName The campsite's name, which is also its document ID.
     * @throws IllegalArgumentException if the name is blank or contains "/".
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

    /** A valid campsite code, but no campsite has that name any more. */
    data class CampsiteMissing(val campsiteName: String) : CampsiteScanResult

    /** A valid code for an existing campsite. */
    data class Found(val campsiteName: String) : CampsiteScanResult
}

/**
 * Decides what to do with a scan result.
 *
 * @param contents The scanned text, or null if nothing was scanned.
 * @param campsiteExists Checks whether a campsite with this name exists, or null to skip
 * the check (the details screen then shows its own "Campsite not found" message).
 * @param permissionDenied true if the scanner reported that camera permission was refused.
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