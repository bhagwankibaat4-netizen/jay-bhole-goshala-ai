package com.example.core

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.example.R
import com.example.data.model.Cattle
import com.example.data.model.Donation
import com.example.data.model.FeedAndOperationLog
import com.example.data.model.HealthRecord
import com.google.firebase.firestore.FieldValue
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ParsedCattleQr(
    val cowDocId: String?,
    val animalCode: String?,
    val rawValue: String
)

object QrAndExportUtils {

    /** Verified real Firebase Hosting domain for project gen-lang-client-0821187064 (app/google-services.json). */
    const val PUBLIC_HOSTING_BASE_URL = "https://gen-lang-client-0821187064.web.app"

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_\\-]{4,128}$")
    private val PUBLIC_ANIMAL_CODE_REGEX = Regex("^[A-Z0-9][A-Z0-9_\\-]{1,39}$")
    private val ANIMAL_CODE_REGEX = Regex("^(?:JBGS|JBG|COW|GAU|CATTLE|G|B|C)-[A-Z0-9\\-]{1,40}$", RegexOption.IGNORE_CASE)

    fun normalizeAnimalCode(raw: String?): String? {
        val cleaned = raw?.trim()?.uppercase(Locale.US) ?: return null
        return cleaned.takeIf { PUBLIC_ANIMAL_CODE_REGEX.matches(it) }
    }

    /**
     * Validates that a QR payload is already a direct, canonical HTTPS Public Profile URL
     * (e.g. `https://gen-lang-client-0821187064.web.app/cattle/JBGS-G-625`) with no trailing slash,
     * no query parameters, no fragments, and no redirects.
     * When [expectedAnimalCode] is supplied and valid, also verifies the encoded ID matches that cow.
     */
    fun isValidPublicCattleQrUrl(qrUrl: String?, expectedAnimalCode: String? = null): Boolean {
        val trimmed = qrUrl?.trim() ?: return false
        val prefix = "$PUBLIC_HOSTING_BASE_URL/cattle/"
        if (!trimmed.startsWith(prefix)) return false
        val encodedId = trimmed.substring(prefix.length)
        if (encodedId.isBlank() || encodedId.contains("/") || encodedId.contains("?") || encodedId.contains("#")) {
            return false
        }
        val normalizedEncoded = normalizeAnimalCode(encodedId) ?: return false
        if (encodedId != normalizedEncoded) return false
        val expectedNorm = normalizeAnimalCode(expectedAnimalCode)
        return expectedNorm == null || normalizedEncoded == expectedNorm
    }

    /**
     * Builds the permanent HTTPS Firebase Hosting Digital Cow ID Card URL for Google Lens / web QR scans.
     * Contains ONLY the clean Animal Code — NEVER exposes Firebase Document IDs or sensitive data.
     */
    fun buildPublicCattleQrUrl(animalCode: String): String {
        val normalized = normalizeAnimalCode(animalCode) ?: return ""
        return "$PUBLIC_HOSTING_BASE_URL/cattle/$normalized"
    }

    /**
     * Resolves the canonical public HTTPS QR URL for any Cattle record.
     * Preserves an already-valid HTTPS QR URL untouched (no regeneration needed),
     * while seamlessly upgrading legacy cows (`JBGS:CATTLE:...`) to the direct HTTPS URL.
     */
    fun resolvePublicCattleQrUrl(cattle: Cattle): String {
        val existing = cattle.qrPayload.trim()
        if (isValidPublicCattleQrUrl(existing, cattle.animalCode)) {
            return existing
        }
        val urlFromCode = buildPublicCattleQrUrl(cattle.animalCode)
        if (urlFromCode.isNotBlank()) return urlFromCode
        if (isValidPublicCattleQrUrl(existing)) return existing
        return buildCattleQrPayload(cattle.id, cattle.animalCode)
    }

    /**
     * Canonical permanent QR payload for newly generated cow QR codes.
     * Uses the real Firebase Hosting HTTPS URL (`https://gen-lang-client-0821187064.web.app/cattle/<ANIMAL_CODE>`)
     * so scanning via Google Lens or any third-party QR scanner opens the Digital Cow ID Card directly.
     * Never exposes Firebase document IDs when a valid Animal Code is present.
     */
    fun buildCattleQrPayload(cowDocId: String, animalCode: String): String {
        val publicUrl = buildPublicCattleQrUrl(animalCode)
        if (publicUrl.isNotBlank()) return publicUrl
        val cleanCode = animalCode.trim()
        if (cleanCode.isNotBlank()) return "JBGS:CATTLE::$cleanCode"
        val cleanId = cowDocId.trim()
        return if (cleanId.isNotBlank()) "JBGS:CATTLE:$cleanId" else ""
    }

    /**
     * Builds the strictly whitelisted public-safe Firestore map for `/publicCattleCards/{animalCode}`.
     * Returns null if the cow is not Admin-approved (`publicApproved != true`) or lacks a valid Animal Code.
     * NEVER includes internal `notes`, `costInr`, Firebase `cattleId`, phone numbers, private addresses, or `createdBy`.
     */
    fun buildPublicCattleCardMap(
        cattle: Cattle,
        resolvedPhotoUrl: String? = cattle.photoUri,
        photoDataUrl: String? = null,
        lastHealthCheckup: String? = null,
        healthRecords: List<HealthRecord> = emptyList(),
        latestFeedLog: FeedAndOperationLog? = null,
        useServerTimestamp: Boolean = true
    ): Map<String, Any>? {
        if (!cattle.publicApproved) return null
        val normalizedCode = normalizeAnimalCode(cattle.animalCode) ?: return null
        val qrUrl = buildPublicCattleQrUrl(normalizedCode)
        val httpsPhoto = resolvedPhotoUrl?.trim()?.takeIf {
            it.startsWith("https://", ignoreCase = true)
        }?.take(2000)
        val safeDataUrl = photoDataUrl?.trim()?.takeIf {
            it.startsWith("data:image/", ignoreCase = true) && it.length <= 260_000
        }

        val matchingHealth = healthRecords
            .filter { rec ->
                (cattle.id.isNotBlank() && rec.cattleId == cattle.id) ||
                    rec.animalCode.equals(normalizedCode, ignoreCase = true)
            }
            .sortedByDescending { it.createdAt?.seconds ?: 0L }
            .take(15)

        val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val sanitizedHealthHistory: List<Map<String, Any>> = matchingHealth.map { rec ->
            val recDate = rec.createdAt?.toDate()?.let { dateFormatter.format(it) }.orEmpty()
            val entry = mutableMapOf<String, Any>(
                "recordType" to rec.recordType.trim().uppercase(Locale.US).takeIf {
                    it in setOf("VACCINATION", "TREATMENT", "VET_VISIT", "WEIGHT_CHECK")
                }.orEmpty().ifBlank { "VET_VISIT" },
                "title" to rec.title.trim().take(120)
            )
            rec.medicine.trim().takeIf { it.isNotBlank() }?.let { entry["medicine"] = it.take(160) }
            rec.vetName.trim().takeIf { it.isNotBlank() }?.let { entry["vetName"] = it.take(100) }
            if (rec.weightKg > 0.0) entry["weightKg"] = rec.weightKg.coerceIn(0.0, 2000.0)
            rec.nextFollowUpDate.trim().takeIf { it.isNotBlank() }?.let { entry["nextFollowUpDate"] = it.take(30) }
            if (recDate.isNotBlank()) entry["dateStr"] = recDate
            entry
        }

        val derivedLastCheckup = lastHealthCheckup?.trim()?.takeIf { it.isNotBlank() }
            ?: matchingHealth.firstOrNull()?.let { rec ->
                val recDate = rec.createdAt?.toDate()?.let { dateFormatter.format(it) }.orEmpty()
                listOf(rec.title.trim().ifBlank { rec.recordType }, recDate.takeIf { it.isNotBlank() })
                    .filterNotNull()
                    .joinToString(" • ")
            }

        val map = mutableMapOf<String, Any>(
            "animalCode" to normalizedCode,
            "name" to cattle.name.trim().ifBlank { normalizedCode }.take(80),
            "category" to cattle.category.trim().uppercase(Locale.US).takeIf {
                it in setOf("COW", "BULL", "CALF")
            }.orEmpty().ifBlank { "COW" },
            "breed" to cattle.breed.trim().ifBlank { "देसी" }.take(80),
            "sex" to cattle.sex.trim().uppercase(Locale.US).takeIf {
                it in setOf("FEMALE", "MALE")
            }.orEmpty().ifBlank { "FEMALE" },
            "ageText" to cattle.ageText.trim().ifBlank { "-" }.take(40),
            "birthDate" to cattle.birthDate.trim().take(30),
            "colour" to cattle.colour.trim().ifBlank { "-" }.take(40),
            "weightKg" to cattle.weightKg.coerceIn(0.0, 2000.0),
            "entryDate" to cattle.entryDate.trim().ifBlank { "-" }.take(30),
            "shedNumber" to cattle.shedNumber.trim().take(30),
            "healthStatus" to cattle.healthStatus.trim().uppercase(Locale.US).takeIf {
                it in setOf("HEALTHY", "SICK", "UNDER_TREATMENT", "RECOVERING")
            }.orEmpty().ifBlank { "HEALTHY" },
            "identificationMarks" to cattle.identificationMarks.trim().take(200),
            "sponsorshipAvailable" to cattle.sponsorshipAvailable,
            "monthlySupportInr" to cattle.monthlySupportInr.coerceIn(0L, 500_000L),
            "goshalaNameHi" to GosalaBrand.NAME_HI,
            "goshalaNameEn" to GosalaBrand.NAME_EN,
            "goshalaAddressHi" to GosalaBrand.ADDRESS_HI,
            "goshalaAddressEn" to GosalaBrand.ADDRESS_EN,
            "qrUrl" to qrUrl,
            "publicApproved" to true,
            "updatedAt" to if (useServerTimestamp) FieldValue.serverTimestamp() else System.currentTimeMillis()
        )
        cattle.vaccinationSummary?.trim()?.takeIf { it.isNotBlank() }?.let {
            map["vaccinationSummary"] = it.take(500)
        }
        derivedLastCheckup?.takeIf { it.isNotBlank() }?.let {
            map["lastHealthCheckup"] = it.take(120)
        }
        if (sanitizedHealthHistory.isNotEmpty()) {
            map["healthHistory"] = sanitizedHealthHistory
        }
        if (latestFeedLog != null && latestFeedLog.logDate.isNotBlank()) {
            map["feedSummary"] = mapOf(
                "logDate" to latestFeedLog.logDate.trim().take(30),
                "greenFodderKg" to latestFeedLog.greenFodderKg.coerceIn(0.0, 100_000.0),
                "dryFodderBhusaKg" to latestFeedLog.dryFodderBhusaKg.coerceIn(0.0, 100_000.0),
                "concentrateKg" to latestFeedLog.concentrateKg.coerceIn(0.0, 50_000.0),
                "waterLiters" to latestFeedLog.waterLiters.coerceIn(0.0, 500_000.0),
                "shedCleaned" to latestFeedLog.shedCleaned
            )
        }
        if (!httpsPhoto.isNullOrBlank()) {
            map["photoUrl"] = httpsPhoto
        }
        if (!safeDataUrl.isNullOrBlank()) {
            map["photoDataUrl"] = safeDataUrl
        }
        return map
    }

    /**
     * Parses scanned QR text or manual Cow ID input into structured Firebase Cow ID / Animal Code.
     * Supports:
     * - New Firebase Hosting HTTPS URL: https://gen-lang-client-0821187064.web.app/cattle/JBGS-G-357
     * - Legacy Canonical: JBGS:CATTLE:<firebaseDocId>:<animalCode>
     * - Legacy 1-part canonical: JBGS:CATTLE:<firebaseDocId> or JBGS:CATTLE:<animalCode>
     * - Legacy prefixes: JBGS-CATTLE:<id>, CATTLE:<id>, COW:<id>, JBGS|CATTLE|<id>|<code>
     * - Legacy JSON: {"id":"...","animalCode":"..."} / {"cowId":"...","code":"..."}
     * - Deep-link / URL: jbgs://cattle/<id>, https://.../cattle/<id>, ?cowId=<id>&animalCode=<code>
     * - Direct Animal Code (e.g. JBGS-G-101, JBG-1234, COW-101)
     * - Direct Firebase document ID
     */
    fun parseCattleQrPayload(raw: String): ParsedCattleQr? {
        val trimmed = raw.replace("\uFEFF", "").trim()
        if (trimmed.isBlank()) return null

        // 1. Canonical legacy format: JBGS:CATTLE:<docId>:<animalCode> or JBGS:CATTLE:<docIdOrCode>
        if (trimmed.startsWith("JBGS:CATTLE:", ignoreCase = true)) {
            val rest = trimmed.substring(12).trim()
            if (rest.isBlank()) return null
            val parts = rest.split(":")
            if (parts.size >= 2) {
                val rawDoc = parts[0].trim()
                val rawCode = parts[1].trim()
                val docId = rawDoc.takeIf { SAFE_ID_REGEX.matches(it) }
                val code = rawCode.takeIf { it.isNotBlank() && it.length <= 60 && !it.contains(" ") }
                if (docId == null && code == null) return null
                return ParsedCattleQr(cowDocId = docId, animalCode = code, rawValue = trimmed)
            } else {
                val single = parts[0].trim()
                if (!SAFE_ID_REGEX.matches(single)) return null
                val normalizedCode = if (ANIMAL_CODE_REGEX.matches(single)) {
                    single.uppercase(Locale.US)
                } else {
                    single
                }
                return ParsedCattleQr(cowDocId = single, animalCode = normalizedCode, rawValue = trimmed)
            }
        }

        // 2. Legacy pipe-delimited format: JBGS|CATTLE|<docId>|<animalCode>
        if (trimmed.startsWith("JBGS|CATTLE|", ignoreCase = true)) {
            val rest = trimmed.substring(12).trim()
            if (rest.isBlank()) return null
            val parts = rest.split("|")
            val docId = parts.getOrNull(0)?.trim()?.takeIf { SAFE_ID_REGEX.matches(it) }
            val code = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() && it.length <= 60 && !it.contains(" ") }
            if (docId == null && code == null) return null
            return ParsedCattleQr(
                cowDocId = docId,
                animalCode = code ?: docId,
                rawValue = trimmed
            )
        }

        // 3. Legacy prefixed formats: JBGS-CATTLE:<id>, CATTLE:<id>, COW:<id>, ANIMAL_ID:<id>
        val legacyPrefixRegex = Regex("^(?:JBGS[\\-_]CATTLE|CATTLE_ID|CATTLE|COW_ID|COW|ANIMAL_ID)[:=/](.+)$", RegexOption.IGNORE_CASE)
        legacyPrefixRegex.matchEntire(trimmed)?.let { match ->
            val rest = match.groupValues[1].trim()
            if (rest.isBlank()) return null
            val parts = rest.split(":", "|", ",")
            if (parts.size >= 2) {
                val docId = parts[0].trim().takeIf { SAFE_ID_REGEX.matches(it) }
                val code = parts[1].trim().takeIf { it.isNotBlank() && it.length <= 60 && !it.contains(" ") }
                if (docId != null || code != null) {
                    return ParsedCattleQr(cowDocId = docId, animalCode = code, rawValue = trimmed)
                }
            } else if (SAFE_ID_REGEX.matches(rest)) {
                val code = if (ANIMAL_CODE_REGEX.matches(rest)) rest.uppercase(Locale.US) else rest
                return ParsedCattleQr(cowDocId = rest, animalCode = code, rawValue = trimmed)
            }
            return null
        }

        // 4. Legacy JSON QR format: {"id":"...","animalCode":"..."}
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val parsedJson = runCatching { JSONObject(trimmed) }.getOrNull()
            if (parsedJson != null) {
                val docId = listOf("docId", "documentId", "cattleId", "cowId", "id")
                    .firstNotNullOfOrNull { key ->
                        parsedJson.optString(key, "").trim().takeIf { SAFE_ID_REGEX.matches(it) }
                    }
                val code = listOf("animalCode", "animalId", "cowCode", "code")
                    .firstNotNullOfOrNull { key ->
                        parsedJson.optString(key, "").trim().takeIf { it.isNotBlank() && it.length <= 60 && !it.contains(" ") }
                    }
                if (docId != null || code != null) {
                    return ParsedCattleQr(cowDocId = docId, animalCode = code, rawValue = trimmed)
                }
            }
            return null
        }

        // 5. Official Firebase Hosting HTTPS URL or deep-link (jbgs://cattle/<id>, https://gen-lang-client-0821187064.web.app/cattle/<animalCode>)
        if (trimmed.contains("://")) {
            val scheme = trimmed.substringBefore("://").lowercase(Locale.US)
            if (scheme !in setOf("https", "http", "jbgs")) return null

            val withoutScheme = trimmed.substringAfter("://")
            val hostAndPath = withoutScheme.substringBefore("?").substringBefore("#")
            val queryPart = trimmed.substringAfter("?", "").substringBefore("#")

            // Strict path check:
            // - jbgs://cattle/<token> or jbgs://cow/<token>
            // - https://<host>/cattle/<token> or https://<host>/cow/<token>
            val pathToken = if (scheme == "jbgs") {
                Regex("^(?:cattle|cow)/([^/]+)/?$", RegexOption.IGNORE_CASE)
                    .matchEntire(hostAndPath)
                    ?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { SAFE_ID_REGEX.matches(it) }
            } else {
                val pathPart = if (hostAndPath.contains("/")) "/" + hostAndPath.substringAfter("/") else ""
                Regex("^/(?:cattle|cow)/([^/]+)/?$", RegexOption.IGNORE_CASE)
                    .matchEntire(pathPart)
                    ?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { SAFE_ID_REGEX.matches(it) }
            }

            val queryCowId = if (queryPart.isNotBlank()) {
                Regex("(?:^|&)(?:cowId|cattleId|docId|documentId)=([A-Za-z0-9_\\-]{4,128})(?:&|$)", RegexOption.IGNORE_CASE)
                    .find(queryPart)?.groupValues?.getOrNull(1)
            } else null

            val queryCode = if (queryPart.isNotBlank()) {
                Regex("(?:^|&)(?:animalCode|animalId|code|id)=([A-Za-z0-9_\\-]{2,60})(?:&|$)", RegexOption.IGNORE_CASE)
                    .find(queryPart)?.groupValues?.getOrNull(1)
            } else null

            if (pathToken == null && queryCowId == null && queryCode == null) return null

            if (queryCowId != null && queryCode != null) {
                return ParsedCattleQr(
                    cowDocId = queryCowId,
                    animalCode = queryCode.uppercase(Locale.US),
                    rawValue = trimmed
                )
            }

            val single = pathToken ?: queryCowId ?: queryCode!!
            // For our official Firebase Hosting URLs (/cattle/JBGS-G-357), prioritize animalCode cleanly
            if (ANIMAL_CODE_REGEX.matches(single)) {
                return ParsedCattleQr(
                    cowDocId = null,
                    animalCode = single.uppercase(Locale.US),
                    rawValue = trimmed
                )
            }
            return ParsedCattleQr(
                cowDocId = single.takeIf { SAFE_ID_REGEX.matches(it) },
                animalCode = normalizeAnimalCode(single) ?: single,
                rawValue = trimmed
            )
        }

        // 6. Direct Animal Code (e.g. JBGS-G-101, JBG-1234, COW-101)
        if (ANIMAL_CODE_REGEX.matches(trimmed)) {
            return ParsedCattleQr(cowDocId = null, animalCode = trimmed.uppercase(Locale.US), rawValue = trimmed)
        }

        // 7. Direct Firebase Unique Cow ID (no spaces or special URI/invalid chars)
        if (SAFE_ID_REGEX.matches(trimmed)) {
            return ParsedCattleQr(cowDocId = trimmed, animalCode = trimmed, rawValue = trimmed)
        }

        return null
    }

    /**
     * Decodes a QR code from a CameraX Y-plane grayscale byte array using ZXing.
     * Uses multiple binarizers (Hybrid, GlobalHistogram, Inverted) and handles 90°/270° rotated
     * Android camera frames for reliable decoding on physical devices.
     */
    fun decodeQrFromYuvByteArray(
        yBytes: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0
    ): String? {
        if (width <= 0 || height <= 0 || yBytes.size < width * height) return null
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
        }
        return try {
            val directSource = PlanarYUVLuminanceSource(
                yBytes, width, height, 0, 0, width, height, false
            )
            decodeFromLuminanceSource(reader, directSource)?.let { return it }

            val normalizedRot = ((rotationDegrees % 360) + 360) % 360
            if (normalizedRot == 90 || normalizedRot == 270 || width != height) {
                val rotatedBytes = rotateYPlane90Cw(yBytes, width, height)
                val rotatedSource = PlanarYUVLuminanceSource(
                    rotatedBytes, height, width, 0, 0, height, width, false
                )
                decodeFromLuminanceSource(reader, rotatedSource)?.let { return it }
            }
            null
        } finally {
            reader.reset()
        }
    }

    private fun decodeFromLuminanceSource(
        reader: MultiFormatReader,
        source: PlanarYUVLuminanceSource
    ): String? {
        val attempts = listOf(
            { BinaryBitmap(HybridBinarizer(source)) },
            { BinaryBitmap(GlobalHistogramBinarizer(source)) },
            { BinaryBitmap(HybridBinarizer(source.invert())) }
        )
        for (bitmapProvider in attempts) {
            try {
                val text = reader.decodeWithState(bitmapProvider())?.text?.trim()
                if (!text.isNullOrBlank()) return text
            } catch (_: Exception) {
                // Try next binarizer
            } finally {
                reader.reset()
            }
        }
        return null
    }

    private fun rotateYPlane90Cw(src: ByteArray, width: Int, height: Int): ByteArray {
        val dst = ByteArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            val dstCol = height - 1 - y
            for (x in 0 until width) {
                dst[x * height + dstCol] = src[rowOffset + x]
            }
        }
        return dst
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 512): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2
            )
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val fgColor = Color.parseColor("#124B32")
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix[x, y]) fgColor else Color.WHITE
                }
            }
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            bmp
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a professional PVC-style printable Digital Cow ID Card PDF saved to `cacheDir/reports/`.
     * Displays Goshala Logo, Name & Address, Cow Photo (or official default cow placeholder),
     * all 15 cow details, scannable QR Code (Firebase Hosting URL), and Animal ID.
     */
    fun exportDigitalCowIdCardPdf(
        context: Context,
        cattle: Cattle,
        language: AppLanguage,
        lastHealthCheckup: String? = null,
        cowPhotoBitmap: Bitmap? = null
    ): Result<File> {
        return try {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeCode = (normalizeAnimalCode(cattle.animalCode) ?: cattle.id.ifBlank { "COW" })
                .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val outFile = File(reportsDir, "Digital_Cow_ID_${safeCode}_${System.currentTimeMillis()}.pdf")

            val document = PdfDocument()
            try {
                val pageWidth = 595
                val pageHeight = 842
                val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
                drawDigitalCowIdCardOnCanvas(
                    canvas = page.canvas,
                    pageWidth = pageWidth,
                    pageHeight = pageHeight,
                    context = context,
                    cattle = cattle,
                    language = language,
                    lastHealthCheckup = lastHealthCheckup,
                    cowPhotoBitmap = cowPhotoBitmap
                )
                document.finishPage(page)
                FileOutputStream(outFile).use { fos ->
                    document.writeTo(fos)
                }
            } finally {
                runCatching { document.close() }
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun drawDigitalCowIdCardOnCanvas(
        canvas: Canvas,
        pageWidth: Int,
        pageHeight: Int,
        context: Context,
        cattle: Cattle,
        language: AppLanguage,
        lastHealthCheckup: String? = null,
        cowPhotoBitmap: Bitmap? = null
    ) {
        val isEn = language == AppLanguage.ENGLISH
        val qrUrl = resolvePublicCattleQrUrl(cattle)
        val qrBitmap = generateQrBitmap(qrUrl, 320)
        val logoBitmap = runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.img_official_goshala_logo)
        }.getOrNull()
        val displayPhoto = cowPhotoBitmap ?: runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.img_default_cow_1795363316557)
        }.getOrNull()

        // Outer cream background
        val bgPaint = Paint().apply { color = Color.parseColor("#F6F1E6") }
        canvas.drawRect(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat(), bgPaint)

        // Main PVC Card Container
        val cardRect = RectF(28f, 28f, pageWidth - 28f, pageHeight - 28f)
        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val goldBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CFA349")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(cardRect, 20f, 20f, cardBgPaint)

        // Header Banner (Forest Green)
        val headerRect = RectF(28f, 28f, pageWidth - 28f, 136f)
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#124B32") }
        canvas.drawRoundRect(headerRect, 20f, 20f, headerPaint)
        canvas.drawRect(28f, 110f, pageWidth - 28f, 136f, headerPaint)
        val goldBarPaint = Paint().apply { color = Color.parseColor("#CFA349") }
        canvas.drawRect(28f, 136f, pageWidth - 28f, 141f, goldBarPaint)

        // Goshala Logo
        val logoRect = RectF(44f, 44f, 116f, 116f)
        if (logoBitmap != null) {
            canvas.drawBitmap(logoBitmap, null, logoRect, null)
            canvas.drawOval(logoRect, goldBorderPaint)
        }

        // Header Titles
        val orgTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val orgSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4E4BD")
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val orgAddrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6F2EC")
            textSize = 8.4f
        }
        canvas.drawText(if (isEn) GosalaBrand.NAME_EN else GosalaBrand.NAME_HI, 130f, 68f, orgTitlePaint)
        canvas.drawText(
            if (isEn) "OFFICIAL DIGITAL COW ID CARD" else "आधिकारिक डिजिटल गौ पहचान पत्र • DIGITAL COW ID CARD",
            130f,
            88f,
            orgSubPaint
        )
        val addrText = if (isEn) GosalaBrand.ADDRESS_EN else GosalaBrand.ADDRESS_HI
        canvas.drawText(addrText.take(96), 130f, 108f, orgAddrPaint)

        // Animal ID Badge in Header Right
        val badgeRect = RectF(pageWidth - 168f, 46f, pageWidth - 42f, 94f)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D6B47") }
        canvas.drawRoundRect(badgeRect, 10f, 10f, badgePaint)
        canvas.drawRoundRect(badgeRect, 10f, 10f, goldBorderPaint)
        val badgeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4E4BD")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val badgeCodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(if (isEn) "ANIMAL ID" else "पशु ID", badgeRect.left + 10f, badgeRect.top + 17f, badgeLabelPaint)
        canvas.drawText(cattle.animalCode.ifBlank { "-" }.take(14), badgeRect.left + 10f, badgeRect.top + 36f, badgeCodePaint)

        // Photo Frame (Left) + QR Box (Right)
        val photoRect = RectF(46f, 160f, 340f, 355f)
        val photoBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EFE7D7") }
        canvas.drawRoundRect(photoRect, 14f, 14f, photoBgPaint)
        if (displayPhoto != null) {
            val srcW = displayPhoto.width
            val srcH = displayPhoto.height
            val targetRatio = photoRect.width() / photoRect.height()
            val srcRatio = srcW.toFloat() / srcH.coerceAtLeast(1).toFloat()
            val srcRect = if (srcRatio > targetRatio) {
                val cropW = (srcH * targetRatio).toInt().coerceAtMost(srcW)
                val left = (srcW - cropW) / 2
                Rect(left, 0, left + cropW, srcH)
            } else {
                val cropH = (srcW / targetRatio).toInt().coerceAtMost(srcH)
                val top = (srcH - cropH) / 2
                Rect(0, top, srcW, top + cropH)
            }
            canvas.drawBitmap(displayPhoto, srcRect, photoRect, null)
        }
        canvas.drawRoundRect(photoRect, 14f, 14f, goldBorderPaint)

        // QR Card Box (Top Right)
        val qrBoxRect = RectF(358f, 160f, pageWidth - 46f, 355f)
        val qrBoxFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAF8F3") }
        val subtleBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DFD7C6")
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        canvas.drawRoundRect(qrBoxRect, 14f, 14f, qrBoxFill)
        canvas.drawRoundRect(qrBoxRect, 14f, 14f, subtleBorder)
        if (qrBitmap != null) {
            val qrDrawRect = RectF(384f, 174f, 524f, 314f)
            canvas.drawBitmap(qrBitmap, null, qrDrawRect, null)
        }
        val qrCaptionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#124B32")
            textSize = 10.5f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val qrHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4E5D55")
            textSize = 8f
            textAlign = Paint.Align.CENTER
        }
        val qrCenterX = qrBoxRect.centerX()
        canvas.drawText(cattle.animalCode.ifBlank { "-" }, qrCenterX, 332f, qrCaptionPaint)
        canvas.drawText(
            if (isEn) "Scan with Google Lens" else "Google Lens से स्कैन करें",
            qrCenterX,
            346f,
            qrHintPaint
        )

        // Cow Name Banner
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#124B32")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val statusColorHex = when (cattle.healthStatus) {
            "HEALTHY" -> "#166534"
            "SICK" -> "#991B1B"
            else -> "#9A3412"
        }
        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(statusColorHex)
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(cattle.name.ifBlank { "-" }.take(34), 46f, 388f, namePaint)
        val healthLabel = when (cattle.healthStatus) {
            "HEALTHY" -> if (isEn) "HEALTHY" else "स्वस्थ (Healthy)"
            "SICK" -> if (isEn) "SICK" else "अस्वस्थ (Sick)"
            "UNDER_TREATMENT" -> if (isEn) "UNDER TREATMENT" else "उपचाराधीन"
            "RECOVERING" -> if (isEn) "RECOVERING" else "सुधार पर"
            else -> cattle.healthStatus
        }
        canvas.drawText(healthLabel, pageWidth - 46f, 386f, statusPaint)
        canvas.drawLine(46f, 398f, pageWidth - 46f, 398f, subtleBorder)

        // Details Table (All 15 fields from real Firebase data)
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4E5D55")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A241F")
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D96B18")
            textSize = 10.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val notRecorded = if (isEn) "Not recorded" else "रिकॉर्ड उपलब्ध नहीं"
        val categoryLabel = when (cattle.category) {
            "COW" -> if (isEn) "Cow" else "गाय (Cow)"
            "BULL" -> if (isEn) "Bull" else "नंदी / बैल (Bull)"
            "CALF" -> if (isEn) "Calf" else "बछड़ा / बछिया (Calf)"
            else -> cattle.category
        }
        val sexLabel = when (cattle.sex) {
            "FEMALE" -> if (isEn) "Female" else "मादा (Female)"
            "MALE" -> if (isEn) "Male" else "नर (Male)"
            else -> cattle.sex
        }
        val ageDobText = buildString {
            if (cattle.ageText.isNotBlank()) append(cattle.ageText)
            if (cattle.birthDate.isNotBlank()) {
                if (isNotEmpty()) append(" • ")
                append(cattle.birthDate)
            }
        }.ifBlank { notRecorded }

        val gridItems = listOf(
            (if (isEn) "Unique Animal ID" else "पशु पहचान क्रमांक") to cattle.animalCode.ifBlank { notRecorded },
            (if (isEn) "Animal Type" else "पशु प्रकार") to categoryLabel,
            (if (isEn) "Breed" else "नस्ल") to cattle.breed.ifBlank { notRecorded },
            (if (isEn) "Age / Birth Date" else "आयु / जन्म तिथि") to ageDobText,
            (if (isEn) "Colour" else "रंग") to cattle.colour.ifBlank { notRecorded },
            (if (isEn) "Sex" else "लिंग") to sexLabel,
            (if (isEn) "Registration Date" else "पंजीकरण तिथि") to cattle.entryDate.ifBlank { notRecorded },
            (if (isEn) "Current Health Status" else "वर्तमान स्वास्थ्य स्थिति") to healthLabel
        )

        var y = 418f
        canvas.drawText(
            if (isEn) "ANIMAL IDENTITY DETAILS" else "गौवंश पहचान विवरण",
            46f,
            y,
            sectionPaint
        )
        y += 10f
        val colW = (pageWidth - 92f - 12f) / 2f
        gridItems.chunked(2).forEach { pair ->
            pair.forEachIndexed { idx, (lbl, value) ->
                val left = 46f + idx * (colW + 12f)
                val cellRect = RectF(left, y, left + colW, y + 40f)
                canvas.drawRoundRect(cellRect, 8f, 8f, qrBoxFill)
                canvas.drawRoundRect(cellRect, 8f, 8f, subtleBorder)
                canvas.drawText(lbl, left + 10f, y + 14f, labelPaint)
                canvas.drawText(value.take(30), left + 10f, y + 31f, valuePaint)
            }
            y += 48f
        }

        // Full-width Health, Vaccination, Identification Marks & Goshala Address rows
        y += 4f
        canvas.drawText(
            if (isEn) "HEALTH, VACCINATION & IDENTIFICATION" else "स्वास्थ्य, टीकाकरण एवं विशेष पहचान",
            46f,
            y,
            sectionPaint
        )
        y += 10f

        val fullWidthRows = listOf(
            (if (isEn) "Vaccination Record" else "टीकाकरण रिकॉर्ड") to
                (cattle.vaccinationSummary?.takeIf { it.isNotBlank() } ?: notRecorded),
            (if (isEn) "Last Health Checkup" else "अंतिम स्वास्थ्य जांच") to
                (lastHealthCheckup?.takeIf { it.isNotBlank() } ?: notRecorded),
            (if (isEn) "Special Care & Identification Marks" else "विशेष पहचान चिन्ह एवं देखभाल") to
                cattle.identificationMarks.ifBlank { notRecorded },
            (if (isEn) "Goshala Name & Address" else "गौशाला नाम एवं पता") to
                "${if (isEn) GosalaBrand.NAME_EN else GosalaBrand.NAME_HI}, ${if (isEn) GosalaBrand.ADDRESS_EN else GosalaBrand.ADDRESS_HI}"
        )
        fullWidthRows.forEach { (lbl, value) ->
            val cellRect = RectF(46f, y, pageWidth - 46f, y + 38f)
            canvas.drawRoundRect(cellRect, 8f, 8f, qrBoxFill)
            canvas.drawRoundRect(cellRect, 8f, 8f, subtleBorder)
            canvas.drawText(lbl, 56f, y + 14f, labelPaint)
            val rowValuePaint = if (value.length > 78) {
                Paint(valuePaint).apply { textSize = 9.2f }
            } else {
                valuePaint
            }
            canvas.drawText(value.take(120), 56f, y + 30f, rowValuePaint)
            y += 44f
        }

        // Footer Bar
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4E5D55")
            textSize = 8.5f
        }
        canvas.drawText("Web ID Card: $qrUrl", 46f, pageHeight - 44f, footerPaint)

        // Outer Gold Card Border
        canvas.drawRoundRect(cardRect, 20f, 20f, goldBorderPaint)
    }

    fun buildDigitalCowWhatsAppText(cattle: Cattle, language: AppLanguage): String {
        val qrUrl = resolvePublicCattleQrUrl(cattle)
        return if (language == AppLanguage.ENGLISH) {
            buildString {
                appendLine("${GosalaBrand.NAME_EN} — Digital Cow ID Card")
                appendLine("Name: ${cattle.name} (${cattle.animalCode})")
                appendLine("Breed: ${cattle.breed.ifBlank { "-" }} | Health: ${cattle.healthStatus}")
                append("View Digital ID Card: $qrUrl")
            }
        } else {
            buildString {
                appendLine("${GosalaBrand.NAME_HI} — डिजिटल गौ पहचान पत्र")
                appendLine("नाम: ${cattle.name} (${cattle.animalCode})")
                appendLine("नस्ल: ${cattle.breed.ifBlank { "-" }} | स्वास्थ्य: ${cattle.healthStatus}")
                append("डिजिटल पहचान पत्र देखें: $qrUrl")
            }
        }
    }

    fun shareDigitalCowCardOnWhatsApp(context: Context, cattle: Cattle, language: AppLanguage) {
        val message = buildDigitalCowWhatsAppText(cattle, language)
        val encoded = URLEncoder.encode(message, "UTF-8")
        val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=$encoded")).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(waIntent)
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            }
            val chooser = Intent.createChooser(
                fallback,
                str(language, "डिजिटल गौ कार्ड शेयर करें", "Share Digital Cow ID Card")
            ).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
        }
    }

    fun openDigitalCowCardInBrowser(context: Context, cattle: Cattle) {
        val url = resolvePublicCattleQrUrl(cattle)
        if (!url.startsWith("https://", ignoreCase = true)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun nowReadable(): String = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())

    fun exportPdfReport(
        context: Context,
        filePrefix: String,
        title: String,
        subtitle: String,
        headers: List<String>,
        rows: List<List<String>>
    ): Result<File> {
        return try {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeName = filePrefix.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val outFile = File(reportsDir, "${safeName}_${System.currentTimeMillis()}.pdf")

            val document = PdfDocument()
            val pageWidth = 595
            val pageHeight = 842
            val margin = 36f

            val titlePaint = Paint().apply {
                color = Color.parseColor("#124B32")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint().apply {
                color = Color.parseColor("#26352B")
                textSize = 11f
            }
            val headerBgPaint = Paint().apply {
                color = Color.parseColor("#124B32")
            }
            val headerTextPaint = Paint().apply {
                color = Color.WHITE
                textSize = 10f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val rowPaint = Paint().apply {
                color = Color.parseColor("#26352B")
                textSize = 10f
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#D5AD55")
                strokeWidth = 1f
            }

            var pageNumber = 1
            var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            var canvas: Canvas = page.canvas

            fun drawHeader(c: Canvas) {
                c.drawText(GosalaBrand.NAME_HI, margin, 48f, titlePaint)
                c.drawText(title, margin, 70f, subPaint)
                c.drawText("$subtitle | ${nowReadable()}", margin, 86f, subPaint)
                c.drawLine(margin, 96f, pageWidth - margin, 96f, linePaint)

                c.drawRect(margin, 108f, pageWidth - margin, 130f, headerBgPaint)
                val colWidth = (pageWidth - 2 * margin) / headers.size.coerceAtLeast(1)
                headers.forEachIndexed { idx, h ->
                    c.drawText(h.take(18), margin + 6f + idx * colWidth, 123f, headerTextPaint)
                }
            }

            drawHeader(canvas)
            var y = 148f
            val colWidth = (pageWidth - 2 * margin) / headers.size.coerceAtLeast(1)

            if (rows.isEmpty()) {
                canvas.drawText("कोई रिकॉर्ड उपलब्ध नहीं है / No records available.", margin, y, rowPaint)
            } else {
                for (row in rows) {
                    if (y > pageHeight - 50f) {
                        document.finishPage(page)
                        pageNumber++
                        page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                        canvas = page.canvas
                        drawHeader(canvas)
                        y = 148f
                    }
                    row.forEachIndexed { idx, cell ->
                        canvas.drawText(cell.take(20), margin + 6f + idx * colWidth, y, rowPaint)
                    }
                    canvas.drawLine(margin, y + 6f, pageWidth - margin, y + 6f, linePaint)
                    y += 22f
                }
            }

            document.finishPage(page)
            FileOutputStream(outFile).use { fos ->
                document.writeTo(fos)
            }
            document.close()
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun exportExcelCsvReport(
        context: Context,
        filePrefix: String,
        headers: List<String>,
        rows: List<List<String>>
    ): Result<File> {
        return try {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeName = filePrefix.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val outFile = File(reportsDir, "${safeName}_${System.currentTimeMillis()}.csv")

            fun escapeCsv(value: String): String {
                val clean = value.replace("\"", "\"\"")
                return "\"$clean\""
            }

            val sb = StringBuilder()
            sb.append('\uFEFF')
            sb.append(headers.joinToString(",") { escapeCsv(it) }).append("\r\n")
            for (row in rows) {
                sb.append(row.joinToString(",") { escapeCsv(it) }).append("\r\n")
            }

            outFile.writeText(sb.toString(), Charsets.UTF_8)
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    /**
     * Generates a bilingual Official Donation Receipt PDF with Goshala logo & seal.
     * Security & Payment Integrity: Refuses receipt PDF if paymentStatus != VERIFIED_SUCCESS.
     */
    fun exportDonationReceiptPdf(
        context: Context,
        donation: Donation,
        language: AppLanguage
    ): Result<File> {
        if (!donation.isReceiptUnlocked()) {
            return Result.failure(
                IllegalStateException(
                    str(
                        language,
                        "भुगतान सत्यापित (VERIFIED_SUCCESS) होने के बाद ही आधिकारिक रसीद डाउनलोड की जा सकती है।",
                        "Official donation receipt PDF can only be generated after VERIFIED_SUCCESS."
                    )
                )
            )
        }
        return try {
            val receiptsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeNum = donation.receiptNumber.ifBlank { donation.id.ifBlank { "RCPT" } }
                .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            val outFile = File(receiptsDir, "Donation_${safeNum}_${System.currentTimeMillis()}.pdf")

            val document = PdfDocument()
            try {
                val pageWidth = 595
                val pageHeight = 842
                val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
                drawDonationReceiptOnCanvas(
                    canvas = page.canvas,
                    pageWidth = pageWidth,
                    pageHeight = pageHeight,
                    context = context,
                    donation = donation,
                    language = language
                )
                document.finishPage(page)
                FileOutputStream(outFile).use { fos -> document.writeTo(fos) }
            } finally {
                runCatching { document.close() }
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun drawDonationReceiptOnCanvas(
        canvas: Canvas,
        pageWidth: Int,
        pageHeight: Int,
        context: Context,
        donation: Donation,
        language: AppLanguage
    ) {
        val isEn = language == AppLanguage.ENGLISH
        val creamPaint = Paint().apply { color = Color.parseColor("#FCF8F0") }
        val borderPaint = Paint().apply {
            color = Color.parseColor("#CFA349")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val headerPaint = Paint().apply { color = Color.parseColor("#124B32") }
        val goldLinePaint = Paint().apply {
            color = Color.parseColor("#CFA349")
            strokeWidth = 2.5f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4E4BD")
            textSize = 10.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val addrWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 8.2f
        }
        val badgeFillPaint = Paint().apply { color = Color.parseColor("#DCFCE7") }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#166534")
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4E5D55")
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A241F")
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val boxFillPaint = Paint().apply { color = Color.parseColor("#F8F6F0") }
        val boxStrokePaint = Paint().apply {
            color = Color.parseColor("#DFD7C6")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        val cardRect = RectF(24f, 24f, pageWidth - 24f, pageHeight - 24f)
        canvas.drawRoundRect(cardRect, 18f, 18f, creamPaint)
        canvas.drawRoundRect(RectF(24f, 24f, pageWidth - 24f, 128f), 18f, 18f, headerPaint)
        canvas.drawRect(24f, 108f, pageWidth - 24f, 128f, headerPaint)
        canvas.drawLine(24f, 128f, pageWidth - 24f, 128f, goldLinePaint)

        runCatching {
            val logoBmp = BitmapFactory.decodeResource(context.resources, R.drawable.img_official_goshala_logo)
            if (logoBmp != null) {
                canvas.drawBitmap(logoBmp, null, RectF(42f, 40f, 106f, 104f), null)
            }
        }
        canvas.drawText(if (isEn) GosalaBrand.NAME_EN else GosalaBrand.NAME_HI, 120f, 64f, titlePaint)
        canvas.drawText(
            if (isEn) "OFFICIAL VERIFIED DONATION RECEIPT" else "आधिकारिक सत्यापित दान रसीद",
            120f,
            84f,
            subWhitePaint
        )
        canvas.drawText(
            if (isEn) GosalaBrand.ADDRESS_EN else GosalaBrand.ADDRESS_HI,
            120f,
            102f,
            addrWhitePaint
        )
        val regLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4E4BD")
            textSize = 8.2f
        }
        canvas.drawText(
            if (isEn) {
                "Society Reg.: ${GosalaBrand.SOCIETY_REG_NUMBER} | Gaushala Reg.: ${GosalaBrand.GAUSHALA_REG_NUMBER}"
            } else {
                "सोसायटी पंजीयन: ${GosalaBrand.SOCIETY_REG_NUMBER} | गौशाला पंजीयन: ${GosalaBrand.GAUSHALA_REG_NUMBER}"
            },
            120f,
            118f,
            regLinePaint
        )

        // Verified status banner
        canvas.drawRoundRect(RectF(42f, 146f, pageWidth - 42f, 180f), 10f, 10f, badgeFillPaint)
        canvas.drawText(
            if (isEn) "STATUS: VERIFIED PAYMENT (SUCCESS)" else "स्थिति: सत्यापित सफल दान भुगतान (VERIFIED)",
            56f,
            167f,
            badgeTextPaint
        )

        val donorShown = donation.displayDonorName(!isEn)
        val phoneShown = when {
            donation.anonymous -> if (isEn) "Hidden (Anonymous)" else "गोपनीय (गुप्त दान)"
            donation.donorPhone.isNotBlank() -> donation.donorPhone
            else -> "-"
        }
        val refShown = donation.paymentId.ifBlank { donation.paymentProviderRef }.ifBlank { "-" }

        val modeLabelShown = if (donation.paymentMode.equals("CASH", ignoreCase = true) && donation.cashReceiverName.isNotBlank()) {
            "CASH (${if (isEn) "Received by" else "प्राप्तकर्ता"}: ${donation.cashReceiverName.take(28)})"
        } else {
            donation.paymentMode.ifBlank { "UPI" }
        }

        val rows = listOf(
            (if (isEn) "Receipt Number" else "रसीद संख्या") to donation.receiptNumber.ifBlank { "-" },
            (if (isEn) "Donation Date" else "दान तिथि") to donation.dateStr.ifBlank { todayIso() },
            (if (isEn) "Donor Name" else "दानदाता का नाम") to donorShown,
            (if (isEn) "Mobile Number" else "मोबाइल नंबर") to phoneShown,
            (if (isEn) "City / Village" else "शहर / गाँव") to (if (donation.anonymous) "-" else donation.donorCity.ifBlank { "-" }),
            (if (isEn) "Donation Purpose" else "दान उद्देश्य") to donation.purpose.ifBlank { "GAU_SEVA" },
            (if (isEn) "Amount Received" else "प्राप्त दान राशि") to "₹${donation.amountInr.toLong()}",
            (if (isEn) "Payment Mode" else "भुगतान माध्यम") to modeLabelShown,
            (if (isEn) "Payment / UTR / Gateway ID" else "भुगतान / UTR / गेटवे संदर्भ") to refShown,
            (if (isEn) "Order ID" else "ऑर्डर आईडी") to donation.orderId.ifBlank { "-" }
        )

        var y = 200f
        rows.forEach { (lbl, valStr) ->
            val rowRect = RectF(42f, y, pageWidth - 42f, y + 46f)
            canvas.drawRoundRect(rowRect, 8f, 8f, boxFillPaint)
            canvas.drawRoundRect(rowRect, 8f, 8f, boxStrokePaint)
            canvas.drawText(lbl, 56f, y + 17f, labelPaint)
            canvas.drawText(valStr.take(58), 56f, y + 36f, valuePaint)
            y += 54f
        }

        canvas.drawText(
            if (isEn) "Thank you for supporting destitute cows at Jay Bhole Gosala Samiti." else "गौमाता की सेवा में अमूल्य सहयोग हेतु जय भोले गौशाला समिति आपका आभार व्यक्त करती है।",
            42f,
            pageHeight - 54f,
            labelPaint
        )
        canvas.drawRoundRect(cardRect, 18f, 18f, borderPaint)
    }

    fun buildDonationReceiptWhatsAppText(donation: Donation, language: AppLanguage): String {
        val isEn = language == AppLanguage.ENGLISH
        val donorShown = donation.displayDonorName(!isEn)
        val refShown = donation.paymentId.ifBlank { donation.paymentProviderRef }.ifBlank { "-" }
        val cashReceiver = if (donation.paymentMode.equals("CASH", ignoreCase = true) && donation.cashReceiverName.isNotBlank()) {
            donation.cashReceiverName.trim()
        } else ""
        return if (isEn) {
            buildString {
                appendLine("${GosalaBrand.SOCIETY_NAME_EN} — Verified Donation Receipt")
                appendLine(GosalaBrand.ADDRESS_EN)
                appendLine("Society Reg.: ${GosalaBrand.SOCIETY_REG_NUMBER} | Gaushala Reg.: ${GosalaBrand.GAUSHALA_REG_NUMBER}")
                appendLine("Receipt No.: ${donation.receiptNumber}")
                appendLine("Donor: $donorShown")
                appendLine("Amount: ₹${donation.amountInr.toLong()}")
                appendLine("Purpose: ${donation.purpose}")
                appendLine("Date: ${donation.dateStr}")
                if (cashReceiver.isNotBlank()) appendLine("Received By: $cashReceiver")
                appendLine("Payment Ref: $refShown")
                appendLine("Status: ${donation.paymentStatus}")
                append("Portal: $PUBLIC_HOSTING_BASE_URL/donate")
            }
        } else {
            buildString {
                appendLine("${GosalaBrand.SOCIETY_NAME_HI} — सत्यापित दान रसीद")
                appendLine(GosalaBrand.ADDRESS_HI)
                appendLine("सोसायटी पंजीयन: ${GosalaBrand.SOCIETY_REG_NUMBER} | गौशाला पंजीयन: ${GosalaBrand.GAUSHALA_REG_NUMBER}")
                appendLine("रसीद संख्या: ${donation.receiptNumber}")
                appendLine("दानदाता: $donorShown")
                appendLine("दान राशि: ₹${donation.amountInr.toLong()}")
                appendLine("उद्देश्य: ${donation.purpose}")
                appendLine("तिथि: ${donation.dateStr}")
                if (cashReceiver.isNotBlank()) appendLine("प्राप्तकर्ता: $cashReceiver")
                appendLine("भुगतान संदर्भ: $refShown")
                appendLine("स्थिति: सत्यापित सफल (${donation.paymentStatus})")
                append("ऑनलाइन दान पोर्टल: $PUBLIC_HOSTING_BASE_URL/donate")
            }
        }
    }

    fun shareDonationReceiptOnWhatsApp(
        context: Context,
        donation: Donation,
        language: AppLanguage,
        pdfFile: File? = null
    ) {
        if (!donation.isReceiptUnlocked()) return
        val message = buildDonationReceiptWhatsAppText(donation, language)
        if (pdfFile != null && pdfFile.exists()) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, message)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                intent,
                str(language, "दान रसीद शेयर करें", "Share Donation Receipt")
            ).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
            return
        }
        val encoded = URLEncoder.encode(message, "UTF-8")
        val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=$encoded")).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(waIntent)
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            }
            val chooser = Intent.createChooser(
                fallback,
                str(language, "दान रसीद शेयर करें", "Share Donation Receipt")
            ).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
        }
    }

    /**
     * Loads the active Goshala Donation QR code as a Bitmap for download or sharing:
     * uses Admin-uploaded official QR URL when available, otherwise generates from the official UPI URI.
     */
    suspend fun loadDonationQrBitmapForExport(
        context: Context,
        uploadedQrUrl: String,
        fallbackUpiUri: String
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cleanUrl = uploadedQrUrl.trim()
        if (cleanUrl.startsWith("https://", ignoreCase = true) || cleanUrl.startsWith("http://", ignoreCase = true)) {
            val netBmp = runCatching {
                withTimeout(10_000L) {
                    val conn = java.net.URL(cleanUrl).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 8_000
                    conn.readTimeout = 8_000
                    conn.instanceFollowRedirects = true
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { BitmapFactory.decodeStream(it) }
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
            }.getOrNull()
            if (netBmp != null) return@withContext netBmp
        } else if (cleanUrl.startsWith("content://", ignoreCase = true) || cleanUrl.startsWith("file://", ignoreCase = true)) {
            val localBmp = runCatching {
                context.contentResolver.openInputStream(Uri.parse(cleanUrl))?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            if (localBmp != null) return@withContext localBmp
        } else if (fallbackUpiUri.contains("7016349563%40kotakbank", ignoreCase = true) ||
            fallbackUpiUri.contains("7016349563@kotakbank", ignoreCase = true)
        ) {
            val bundledBmp = runCatching {
                BitmapFactory.decodeResource(context.resources, com.example.R.drawable.img_initial_kotak_811_qr)
            }.getOrNull()
            if (bundledBmp != null) return@withContext bundledBmp
        }
        val cleanUri = fallbackUpiUri.trim()
        if (cleanUri.isNotBlank()) {
            runCatching { generateQrBitmap(cleanUri, 720) }.getOrNull()
        } else null
    }

    /**
     * Saves the Donation QR Bitmap to cache (for FileProvider) and also inserts into MediaStore Pictures
     * on Android 10+ so donors can open it from Gallery/Downloads without any storage permissions.
     */
    fun saveDonationQrBitmap(context: Context, bitmap: Bitmap, fileNamePrefix: String = "JayBholeGoshala_UPI_QR"): Result<File> {
        return try {
            val qrDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeName = fileNamePrefix.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            val fileName = "${safeName}_${System.currentTimeMillis()}.png"
            val outFile = File(qrDir, fileName)
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/JayBholeGosala")
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                }
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Shares the Donation QR Bitmap along with official Goshala UPI & bank details.
     */
    fun shareDonationQrBitmap(
        context: Context,
        bitmap: Bitmap,
        payeeName: String,
        upiVpa: String,
        bankSummary: String,
        language: AppLanguage
    ) {
        val saved = saveDonationQrBitmap(context, bitmap).getOrNull() ?: return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", saved)
        val caption = buildString {
            appendLine(payeeName.ifBlank { GosalaBrand.NAME_HI })
            if (upiVpa.isNotBlank()) appendLine("${str(language, "आधिकारिक UPI ID", "Official UPI ID")}: $upiVpa")
            if (bankSummary.isNotBlank()) appendLine(bankSummary)
            append("${str(language, "ऑनलाइन दान पोर्टल", "Online Donation Portal")}: $PUBLIC_HOSTING_BASE_URL/donate")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(
            intent,
            str(language, "गौशाला दान QR कोड शेयर करें", "Share Goshala Donation QR Code")
        ).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }
}
