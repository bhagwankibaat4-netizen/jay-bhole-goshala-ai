package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.AppLanguage
import com.example.core.DonationDateRangeFilter
import com.example.core.DonationReportExporter
import com.example.core.QrAndExportUtils
import com.example.core.str
import com.example.data.model.Donation
import com.example.data.model.DonationPaymentHelper
import com.example.data.repository.GatewayOrderResult
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import androidx.compose.foundation.verticalScroll

@Composable
fun DonationPrePaymentConfirmDialog(
    language: AppLanguage,
    amountInr: Double,
    donorName: String,
    donorPhone: String,
    anonymous: Boolean,
    purpose: String,
    paymentMode: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isHindi = language == AppLanguage.HINDI
    val displayDonor = when {
        anonymous -> str(language, "गुप्त दाता", "Anonymous Donor")
        donorName.isNotBlank() -> donorName.trim()
        else -> str(language, "गौसेवक (वैकल्पिक)", "Gau Sevak (Optional)")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("donation_confirm_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = ForestGreen,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = str(language, "भुगतान से पहले विवरण की पुष्टि करें", "Confirm Donation Details"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SoftGreenTint.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${str(language, "दान राशि", "Amount")}: ₹${amountInr.toLong()}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = ForestGreen
                        )
                        Text(
                            text = "${str(language, "दानदाता", "Donor")}: $displayDonor",
                            style = MaterialTheme.typography.bodySmall,
                            color = DarkText
                        )
                        if (donorPhone.isNotBlank()) {
                            Text(
                                text = "${str(language, "मोबाइल", "Mobile")}: ${donorPhone.trim()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = DarkText
                            )
                        }
                        Text(
                            text = "${str(language, "उद्देश्य", "Purpose")}: ${DonationReportExporter.purposeLabel(purpose, isHindi)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = DarkText
                        )
                        Text(
                            text = "${str(language, "माध्यम", "Payment Mode")}: ${DonationPaymentHelper.modeLabel(paymentMode, isHindi)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Saffron
                        )
                    }
                }
                Text(
                    text = str(
                        language,
                        "ऑनलाइन Razorpay भुगतान सर्वर सत्यापन (Webhook / HMAC + API जाँच) के बाद ही रसीद सक्रिय करेगा। यदि भुगतान रद्द या असफल होता है, तो रसीद जारी नहीं होगी।",
                        "Receipts are unlocked strictly after server verification. Cancelled or failed attempts never generate a verified receipt."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("donation_confirm_proceed_btn")
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(str(language, "पुष्टि करें व आगे बढ़ें", "Confirm & Proceed"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("donation_confirm_cancel_btn")
            ) {
                Text(str(language, "बदलें / वापस जाएं", "Edit / Back"))
            }
        }
    )
}

@Composable
fun DonationDateRangeAndExportCard(
    language: AppLanguage,
    selectedRangeFilter: DonationDateRangeFilter,
    customStartIso: String,
    customEndIso: String,
    filteredDonations: List<Donation>,
    includeContactInExport: Boolean,
    onSelectRangeFilter: (DonationDateRangeFilter) -> Unit,
    onCustomStartChange: (String) -> Unit,
    onCustomEndChange: (String) -> Unit
) {
    val context = LocalContext.current
    val isHindi = language == AppLanguage.HINDI
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("donation_admin_filter_export_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.DateRange, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(18.dp))
                Text(
                    text = str(language, "तिथि फ़िल्टर व रिपोर्ट निर्यात (PDF / CSV)", "Date Range Filter & Report Export"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = ForestGreen
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DonationDateRangeFilter.entries.forEach { rf ->
                    FilterChip(
                        selected = selectedRangeFilter == rf,
                        onClick = { onSelectRangeFilter(rf) },
                        label = {
                            Text(
                                if (isHindi) rf.labelHi else rf.labelEn,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.testTag("donation_daterange_${rf.name}")
                    )
                }
            }

            if (selectedRangeFilter == DonationDateRangeFilter.CUSTOM) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customStartIso,
                        onValueChange = onCustomStartChange,
                        label = { Text(str(language, "प्रारंभ तिथि (YYYY-MM-DD)", "From (YYYY-MM-DD)")) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("donation_custom_start_date")
                    )
                    OutlinedTextField(
                        value = customEndIso,
                        onValueChange = onCustomEndChange,
                        label = { Text(str(language, "अंतिम तिथि (YYYY-MM-DD)", "To (YYYY-MM-DD)")) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("donation_custom_end_date")
                    )
                }
            }

            val rangeLabel = if (selectedRangeFilter == DonationDateRangeFilter.CUSTOM) {
                "${customStartIso.ifBlank { "..." }} -> ${customEndIso.ifBlank { "..." }}"
            } else {
                if (isHindi) selectedRangeFilter.labelHi else selectedRangeFilter.labelEn
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                DonationReportExporter.exportDonationSummaryPdf(
                                    context = context,
                                    donations = filteredDonations,
                                    dateRangeLabel = rangeLabel,
                                    isHindi = isHindi
                                )
                            }
                            res.onSuccess { file ->
                                QrAndExportUtils.shareFile(
                                    context,
                                    file,
                                    "application/pdf",
                                    str(language, "दान PDF रिपोर्ट साझा करें", "Share Donation PDF Report")
                                )
                            }.onFailure { err ->
                                Toast.makeText(context, err.localizedMessage ?: "PDF error", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("admin_export_donation_pdf_btn")
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp), tint = ForestGreen)
                    Spacer(Modifier.width(4.dp))
                    Text(str(language, "PDF रिपोर्ट", "PDF Report"))
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                DonationReportExporter.exportDonationCsv(
                                    context = context,
                                    donations = filteredDonations,
                                    isHindi = isHindi,
                                    includeContactDetails = includeContactInExport
                                )
                            }
                            res.onSuccess { file ->
                                QrAndExportUtils.shareFile(
                                    context,
                                    file,
                                    "text/csv",
                                    str(language, "दान CSV/Excel रिपोर्ट साझा करें", "Share Donation CSV Report")
                                )
                            }.onFailure { err ->
                                Toast.makeText(context, err.localizedMessage ?: "CSV error", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("admin_export_donation_csv_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp), tint = Saffron)
                    Spacer(Modifier.width(4.dp))
                    Text(str(language, "CSV / Excel", "CSV / Excel"))
                }
            }
        }
    }
}

@Composable
fun DonationDynamicQrAndStatusCard(
    language: AppLanguage,
    orderResult: GatewayOrderResult,
    isSubmitting: Boolean,
    onCheckStatus: (String) -> Unit
) {
    val dynamicQrBitmap = remember(orderResult.upiQrString) {
        orderResult.upiQrString.takeIf { it.isNotBlank() }?.let {
            runCatching { QrAndExportUtils.generateQrBitmap(it, 480) }.getOrNull()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("razorpay_dynamic_qr_panel"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (orderResult.dynamicQrEnabled && (orderResult.qrImageUrl.startsWith("https://") || dynamicQrBitmap != null)) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.White,
                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f))
            ) {
                if (orderResult.qrImageUrl.startsWith("https://")) {
                    AsyncImage(
                        model = orderResult.qrImageUrl,
                        contentDescription = str(language, "Razorpay डायनामिक UPI QR कोड", "Razorpay Dynamic UPI QR Code"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(176.dp)
                            .padding(8.dp)
                            .testTag("razorpay_dynamic_qr_image")
                    )
                } else if (dynamicQrBitmap != null) {
                    Image(
                        bitmap = dynamicQrBitmap.asImageBitmap(),
                        contentDescription = str(language, "Razorpay डायनामिक UPI QR कोड", "Razorpay Dynamic UPI QR Code"),
                        modifier = Modifier
                            .size(176.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(6.dp)
                            .testTag("razorpay_dynamic_qr_image")
                    )
                }
            }
            Text(
                text = str(
                    language,
                    "इस ऑर्डर के लिए डायनामिक Razorpay QR तैयार है (${orderResult.qrId}) — स्कैन करके भुगतान करें।",
                    "Dynamic Razorpay QR ready (${orderResult.qrId}) — scan to pay exact order amount."
                ),
                style = MaterialTheme.typography.labelSmall,
                color = ForestGreen,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (orderResult.donationId.isNotBlank()) {
            OutlinedButton(
                onClick = { onCheckStatus(orderResult.donationId) },
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("check_gateway_status_btn")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(str(language, "सर्वर से भुगतान स्थिति जाँचें", "Check Server Payment Status"))
            }
        }
    }
}
