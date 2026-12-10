package com.example.core

import android.content.Context
import com.example.data.model.Donation
import com.example.data.model.DonationAnalyticsHelper
import com.example.data.model.DonationPaymentHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DonationDateRangeFilter(val labelHi: String, val labelEn: String) {
    ALL("सभी तिथियाँ", "All Dates"),
    TODAY("आज", "Today"),
    LAST_7_DAYS("पिछले 7 दिन", "Last 7 Days"),
    THIS_MONTH("इस माह", "This Month"),
    THIS_YEAR("इस वर्ष", "This Year"),
    CUSTOM("कस्टम तिथि", "Custom Range")
}

object DonationReportExporter {

    private val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun parseDate(dateStr: String): Calendar {
        val cal = Calendar.getInstance()
        val parsed = runCatching { sdf.parse(dateStr) }.getOrNull()
        if (parsed != null) {
            cal.time = parsed
        }
        return cal
    }

    private fun formatDate(cal: Calendar): String {
        return sdf.format(cal.time)
    }

    fun resolvePresetDateRange(
        filter: DonationDateRangeFilter,
        todayIso: String = QrAndExportUtils.todayIso()
    ): Pair<String, String> {
        val baseCal = parseDate(todayIso.take(10))
        return when (filter) {
            DonationDateRangeFilter.ALL -> "" to ""
            DonationDateRangeFilter.TODAY -> {
                val d = formatDate(baseCal)
                d to d
            }
            DonationDateRangeFilter.LAST_7_DAYS -> {
                val end = formatDate(baseCal)
                val startCal = baseCal.clone() as Calendar
                startCal.add(Calendar.DAY_OF_YEAR, -6)
                val start = formatDate(startCal)
                start to end
            }
            DonationDateRangeFilter.THIS_MONTH -> {
                val end = formatDate(baseCal)
                val startCal = baseCal.clone() as Calendar
                startCal.set(Calendar.DAY_OF_MONTH, 1)
                val start = formatDate(startCal)
                start to end
            }
            DonationDateRangeFilter.THIS_YEAR -> {
                val end = formatDate(baseCal)
                val startCal = baseCal.clone() as Calendar
                startCal.set(Calendar.DAY_OF_YEAR, 1)
                val start = formatDate(startCal)
                start to end
            }
            DonationDateRangeFilter.CUSTOM -> "" to ""
        }
    }

    fun filterDonationsByDateRange(
        donations: List<Donation>,
        startDateIso: String,
        endDateIso: String
    ): List<Donation> {
        val startClean = startDateIso.trim().take(10)
        val endClean = endDateIso.trim().take(10)
        if (startClean.isBlank() && endClean.isBlank()) return donations
        return donations.filter { don ->
            val d = don.dateStr.trim().take(10)
            if (d.length < 10) return@filter false
            val afterStart = startClean.isBlank() || d >= startClean
            val beforeEnd = endClean.isBlank() || d <= endClean
            afterStart && beforeEnd
        }
    }

    fun purposeLabel(purpose: String, isHindi: Boolean): String = when (purpose.trim().uppercase()) {
        "GAU_SEVA", "GENERAL" -> if (isHindi) "गौ सेवा / सामान्य दान" else "Gau Seva / General"
        "GREEN_FODDER" -> if (isHindi) "हरा चारा व पोषण" else "Green Fodder"
        "MEDICAL_CARE" -> if (isHindi) "चिकित्सा व औषधि" else "Medical Care"
        "SHED_MAINTENANCE" -> if (isHindi) "गौशाला संचालन" else "Gosala Operations & Shed"
        "SHED_CONSTRUCTION" -> if (isHindi) "शेड निर्माण" else "Shed Construction"
        "EMERGENCY_RESCUE" -> if (isHindi) "आपातकालीन गौ रक्षा" else "Emergency Rescue"
        else -> purpose.ifBlank { if (isHindi) "गौ सेवा" else "Gau Seva" }
    }

    data class DonationPdfSpec(
        val title: String,
        val subtitle: String,
        val headers: List<String>,
        val rows: List<List<String>>
    )

    fun buildDonationSummaryPdfSpec(
        donations: List<Donation>,
        dateRangeLabel: String,
        isHindi: Boolean
    ): DonationPdfSpec {
        val metrics = DonationAnalyticsHelper.computeSummary(donations)
        val title = if (isHindi) {
            "जय भोले गौशाला समिति — दान व भुगतान रिपोर्ट"
        } else {
            "Jay Bhole Gosala Samiti — Donation Report"
        }
        val subtitle = buildString {
            append(if (isHindi) "अवधि: $dateRangeLabel" else "Range: $dateRangeLabel")
            append("  |  ")
            append(
                if (isHindi) {
                    "कुल सत्यापित: ₹${metrics.totalVerifiedInr.toLong()} (${metrics.verifiedCount}) | लंबित: ${metrics.pendingCount} | असफल: ${metrics.failedCount} | रद्द: ${metrics.cancelledCount}"
                } else {
                    "Verified: ₹${metrics.totalVerifiedInr.toLong()} (${metrics.verifiedCount}) | Pending: ${metrics.pendingCount} | Failed: ${metrics.failedCount} | Cancelled: ${metrics.cancelledCount}"
                }
            )
        }
        val headers = listOf(
            if (isHindi) "तिथि" else "Date",
            if (isHindi) "दानदाता" else "Donor",
            if (isHindi) "राशि" else "Amount",
            if (isHindi) "माध्यम" else "Mode",
            if (isHindi) "स्थिति" else "Status",
            if (isHindi) "रसीद/संदर्भ" else "Receipt/Ref"
        )
        val rows = donations.map { d ->
            listOf(
                d.dateStr.ifBlank { "-" },
                d.displayDonorName(isHindi),
                "₹${d.amountInr.toLong()}",
                d.paymentMode.ifBlank { "UPI" },
                DonationPaymentHelper.statusLabel(d.paymentStatus, isHindi),
                d.receiptNumber.ifBlank { d.paymentId.ifBlank { d.paymentProviderRef } }.ifBlank { "-" }
            )
        }
        return DonationPdfSpec(title = title, subtitle = subtitle, headers = headers, rows = rows)
    }

    fun drawDonationSummaryReportOnCanvas(
        canvas: android.graphics.Canvas,
        pageWidth: Int,
        spec: DonationPdfSpec
    ) {
        val margin = 36f
        val titlePaint = android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#124B32")
            textSize = 18f
        }
        val subPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#26352B")
            textSize = 11f
        }
        canvas.drawText(spec.title, margin, 48f, titlePaint)
        canvas.drawText(spec.subtitle, margin, 72f, subPaint)
        val colWidth = (pageWidth - 2 * margin) / spec.headers.size.coerceAtLeast(1)
        spec.headers.forEachIndexed { idx, h ->
            canvas.drawText(h.take(18), margin + 6f + idx * colWidth, 108f, subPaint)
        }
        var y = 132f
        for (row in spec.rows) {
            row.forEachIndexed { idx, cell ->
                canvas.drawText(cell.take(20), margin + 6f + idx * colWidth, y, subPaint)
            }
            y += 20f
        }
    }

    fun exportDonationSummaryPdf(
        context: Context,
        donations: List<Donation>,
        dateRangeLabel: String,
        isHindi: Boolean
    ): Result<File> {
        val spec = buildDonationSummaryPdfSpec(donations, dateRangeLabel, isHindi)
        return QrAndExportUtils.exportPdfReport(
            context = context,
            filePrefix = "Gosala_Donations_Report",
            title = spec.title,
            subtitle = spec.subtitle,
            headers = spec.headers,
            rows = spec.rows
        )
    }

    fun exportDonationCsv(
        context: Context,
        donations: List<Donation>,
        isHindi: Boolean,
        includeContactDetails: Boolean
    ): Result<File> {
        val headers = listOf(
            if (isHindi) "तिथि" else "Date",
            if (isHindi) "रसीद क्र." else "Receipt No",
            if (isHindi) "दानदाता" else "Donor Name",
            if (isHindi) "मोबाइल" else "Phone",
            if (isHindi) "शहर/गाँव" else "City",
            if (isHindi) "उद्देश्य" else "Purpose",
            if (isHindi) "राशि (₹)" else "Amount (INR)",
            if (isHindi) "माध्यम" else "Mode",
            if (isHindi) "स्थिति" else "Status",
            if (isHindi) "UTR / पेमेंट आईडी" else "UTR / Payment ID",
            if (isHindi) "ऑर्डर आईडी" else "Order ID"
        )
        val rows = donations.map { d ->
            val safePhone = if (!includeContactDetails || d.anonymous) "" else d.donorPhone
            val safeCity = if (d.anonymous) "" else d.donorCity
            listOf(
                d.dateStr,
                d.receiptNumber.ifBlank { "-" },
                d.displayDonorName(isHindi),
                safePhone,
                safeCity,
                purposeLabel(d.purpose, isHindi),
                d.amountInr.toLong().toString(),
                d.paymentMode.ifBlank { "UPI" },
                d.paymentStatus,
                d.paymentId.ifBlank { d.paymentProviderRef },
                d.orderId
            )
        }
        return QrAndExportUtils.exportExcelCsvReport(
            context = context,
            filePrefix = "Gosala_Donations_Report",
            headers = headers,
            rows = rows
        )
    }
}
