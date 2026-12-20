package com.example.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.Keep
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.core.AppLanguage
import com.example.core.DonationDateRangeFilter
import com.example.core.DonationReportExporter
import com.example.core.GosalaBrand
import com.example.core.QrAndExportUtils
import com.example.core.str
import com.example.data.model.*
import com.example.data.repository.GatewayOrderResult
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.CowPhotoImage
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.GosalaAsyncResourceImage
import com.example.ui.theme.*
import com.example.ui.viewmodel.DataUiState
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

@Composable
fun DonationAndAdoptionScreen(
    language: AppLanguage,
    session: UserSession,
    cattleList: List<Cattle>,
    donationsState: DataUiState<List<Donation>>,
    sponsorshipsState: DataUiState<List<Sponsorship>>,
    preselectedCattleForSponsor: Cattle?,
    onClearPreselectedCattle: () -> Unit,
    onSubmitDonation: (Donation) -> Unit,
    onVerifyDonation: (String, String) -> Unit,
    onSubmitSponsorship: (Sponsorship) -> Unit,
    onReviewSponsorship: (Sponsorship, Boolean) -> Unit,
    onUpdateDonation: (Donation) -> Unit = {},
    onDeleteDonation: (String) -> Unit = {},
    onUpdateSponsorship: (Sponsorship) -> Unit = {},
    onDeleteSponsorship: (String) -> Unit = {},
    initialTabIndex: Int = 0,
    onVerifySponsorshipPayment: (Sponsorship, String) -> Unit = { _, _ -> },
    publicPaymentConfig: PublicPaymentConfig = PublicPaymentConfig(),
    isSubmitting: Boolean = false,
    activeGatewayOrder: GatewayOrderResult? = null,
    onClearGatewayOrder: () -> Unit = {},
    onCreateOnlineDonationOrder: (Donation, String) -> Unit = { _, _ -> },
    onVerifyOnlineDonationPayment: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onRefundDonation: (Donation, String, String) -> Unit = { _, _, _ -> },
    onSavePublicPaymentConfig: (PublicPaymentConfig) -> Unit = {},
    onReportOnlineDonationFailure: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onReportOnlineDonationCancelled: (String, String, String) -> Unit = { _, _, _ -> },
    onCheckOnlineDonationStatus: (String) -> Unit = {},
    onVerifyDonationWithReason: ((String, String, String) -> Unit)? = null,
    onSavePublicPaymentConfigAsync: (suspend (PublicPaymentConfig) -> Result<Unit>)? = null
) {
    val context = LocalContext.current
    var tabIndex by remember {
        mutableIntStateOf(if (preselectedCattleForSponsor != null || initialTabIndex == 1) 1 else 0)
    }
    var receiptDonation by remember { mutableStateOf<Donation?>(null) }
    var certSponsorship by remember { mutableStateOf<Sponsorship?>(null) }
    var editingDonation by remember { mutableStateOf<Donation?>(null) }
    var deletingDonation by remember { mutableStateOf<Donation?>(null) }
    var refundingDonation by remember { mutableStateOf<Donation?>(null) }
    var showPaymentConfigDialog by remember { mutableStateOf(false) }
    var editingSponsorship by remember { mutableStateOf<Sponsorship?>(null) }
    var deletingSponsorship by remember { mutableStateOf<Sponsorship?>(null) }

    LaunchedEffect(preselectedCattleForSponsor, initialTabIndex) {
        if (preselectedCattleForSponsor != null || initialTabIndex == 1) tabIndex = 1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        TabRow(selectedTabIndex = tabIndex) {
            Tab(
                selected = tabIndex == 0,
                onClick = { tabIndex = 0 },
                text = { Text(str(language, "गौ सेवा दान", "Donate")) },
                modifier = Modifier.testTag("donations_tab_donate")
            )
            Tab(
                selected = tabIndex == 1,
                onClick = { tabIndex = 1 },
                text = { Text(str(language, "गौ-गोद (प्रायोजन)", "Sponsor a Cow")) },
                modifier = Modifier.testTag("donations_tab_sponsor")
            )
        }
        Spacer(Modifier.height(10.dp))

        if (tabIndex == 0) {
            DonationTabContent(
                language = language,
                session = session,
                donationsState = donationsState,
                publicPaymentConfig = publicPaymentConfig,
                isSubmitting = isSubmitting,
                activeGatewayOrder = activeGatewayOrder,
                onClearGatewayOrder = onClearGatewayOrder,
                onSubmitDonation = onSubmitDonation,
                onCreateOnlineDonationOrder = onCreateOnlineDonationOrder,
                onVerifyOnlineDonationPayment = onVerifyOnlineDonationPayment,
                onReportOnlineDonationFailure = onReportOnlineDonationFailure,
                onReportOnlineDonationCancelled = onReportOnlineDonationCancelled,
                onCheckOnlineDonationStatus = onCheckOnlineDonationStatus,
                onVerifyDonation = { id, status, reason ->
                    if (onVerifyDonationWithReason != null) {
                        onVerifyDonationWithReason(id, status, reason)
                    } else {
                        onVerifyDonation(id, status)
                    }
                },
                onOpenReceipt = { receiptDonation = it },
                onEditDonation = { editingDonation = it },
                onRefundDonation = { refundingDonation = it },
                onDeleteDonation = { deletingDonation = it },
                onOpenPaymentConfig = { showPaymentConfigDialog = true }
            )
        } else {
            SponsorshipTabContent(
                language = language,
                session = session,
                cattleList = cattleList,
                sponsorshipsState = sponsorshipsState,
                preselectedCattle = preselectedCattleForSponsor,
                onClearPreselected = onClearPreselectedCattle,
                onSubmitSponsorship = onSubmitSponsorship,
                onReviewSponsorship = onReviewSponsorship,
                onVerifySponsorshipPayment = onVerifySponsorshipPayment,
                onOpenCertificate = { certSponsorship = it },
                onEditSponsorship = { editingSponsorship = it },
                onDeleteSponsorship = { deletingSponsorship = it }
            )
        }
    }

    receiptDonation?.let { don ->
        val unlocked = don.isReceiptUnlocked()
        val isHi = language == AppLanguage.HINDI
        AlertDialog(
            onDismissRequest = { receiptDonation = null },
            title = {
                Text(
                    str(language, "डिजिटल दान रसीद / Donation Receipt", "Digital Donation Receipt"),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(id = R.drawable.img_official_goshala_logo),
                            contentDescription = GosalaBrand.NAME_HI,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column {
                            Text(str(language, GosalaBrand.NAME_HI, GosalaBrand.SOCIETY_NAME_EN), fontWeight = FontWeight.Bold, color = ForestGreen)
                            Text(str(language, GosalaBrand.ADDRESS_HI, GosalaBrand.ADDRESS_EN), style = MaterialTheme.typography.labelSmall)
                            Text(
                                text = str(
                                    language,
                                    "सोसायटी पंजीयन: ${GosalaBrand.SOCIETY_REG_NUMBER} • गौशाला पंजीयन: ${GosalaBrand.GAUSHALA_REG_NUMBER}",
                                    "Society Reg.: ${GosalaBrand.SOCIETY_REG_NUMBER} • Gaushala Reg.: ${GosalaBrand.GAUSHALA_REG_NUMBER}"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    HorizontalDivider()
                    Text("${str(language, "रसीद संख्या", "Receipt No.")}: ${don.receiptNumber.ifBlank { "-" }}")
                    Text("${str(language, "दानदाता", "Donor")}: ${don.displayDonorName(isHi)}")
                    Text("${str(language, "राशि", "Amount")}: ₹${don.amountInr.toLong()}", fontWeight = FontWeight.Bold)
                    Text("${str(language, "उद्देश्य", "Purpose")}: ${don.purpose}")
                    Text("${str(language, "माध्यम", "Mode")}: ${DonationPaymentHelper.modeLabel(don.paymentMode.ifBlank { "UPI" }, isHi)}")
                    Text("${str(language, "संदर्भ / Payment ID", "Ref / Payment ID")}: ${don.paymentId.ifBlank { don.paymentProviderRef }}")
                    if (don.paymentMode == "CASH" && don.cashReceiverName.isNotBlank()) {
                        Text("${str(language, "नकद प्राप्तकर्ता", "Cash Receiver")}: ${don.cashReceiverName}")
                    }
                    if (don.orderId.isNotBlank()) {
                        Text("${str(language, "ऑर्डर आईडी", "Order ID")}: ${don.orderId}")
                    }
                    Text("${str(language, "तिथि", "Date")}: ${don.dateStr}")
                    if (don.failureReason.isNotBlank()) {
                        Text(
                            text = "${str(language, "असफलता कारण", "Failure Reason")}: ${don.failureReason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AlertRed
                        )
                    }
                    if (don.refundStatus == "REFUNDED" || don.paymentStatus == "REFUNDED") {
                        Text(
                            text = "${str(language, "रिफंड संदर्भ", "Refund Ref")}: ${don.refundRef.ifBlank { "-" }} (${don.refundReason})",
                            style = MaterialTheme.typography.labelSmall,
                            color = AlertRed
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (unlocked) SoftGreenTint else SoftGoldTint,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${str(language, "भुगतान स्थिति", "Status")}: ${don.paymentStatus}",
                            color = if (unlocked) GoshalaGreen else Saffron,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    if (!unlocked) {
                        Text(
                            text = str(
                                language,
                                "सत्यापन पूर्ण (VERIFIED_SUCCESS) होने के बाद ही PDF रसीद डाउनलोड और WhatsApp शेयर उपलब्ध होगा।",
                                "PDF download and WhatsApp sharing unlock only after VERIFIED_SUCCESS."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = AlertRed,
                            modifier = Modifier.testTag("receipt_locked_notice")
                        )
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    QrAndExportUtils.exportDonationReceiptPdf(context, don, language).fold(
                                        onSuccess = { pdfFile ->
                                            QrAndExportUtils.shareFile(
                                                context = context,
                                                file = pdfFile,
                                                mimeType = "application/pdf",
                                                chooserTitle = str(language, "दान रसीद PDF सहेजें/शेयर करें", "Save / Share Donation Receipt PDF")
                                            )
                                        },
                                        onFailure = { err ->
                                            Toast.makeText(context, err.message ?: "PDF Error", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                modifier = Modifier.weight(1f).testTag("receipt_pdf_download_btn")
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(str(language, "PDF रसीद", "PDF Receipt"), maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    val pdf = QrAndExportUtils.exportDonationReceiptPdf(context, don, language).getOrNull()
                                    QrAndExportUtils.shareDonationReceiptOnWhatsApp(context, don, language, pdf)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = GoshalaGreen),
                                modifier = Modifier.weight(1f).testTag("receipt_whatsapp_share_btn")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("WhatsApp", maxLines = 1)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { receiptDonation = null }) { Text(str(language, "बंद करें", "Close")) } }
        )
    }

    refundingDonation?.let { don ->
        var refundRef by remember(don.id) { mutableStateOf("") }
        var refundReason by remember(don.id) { mutableStateOf("") }
        var refundErr by remember(don.id) { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { refundingDonation = null },
            title = { Text(str(language, "दान रिफंड दर्ज करें", "Record Donation Refund"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${don.displayDonorName(language == AppLanguage.HINDI)} • ₹${don.amountInr.toLong()} (${don.receiptNumber})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = refundRef,
                        onValueChange = { refundRef = it; refundErr = null },
                        label = { Text(str(language, "रिफंड / बैंक संदर्भ संख्या *", "Refund / Bank Reference *")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("refund_ref_input")
                    )
                    OutlinedTextField(
                        value = refundReason,
                        onValueChange = { refundReason = it; refundErr = null },
                        label = { Text(str(language, "रिफंड का कारण *", "Refund Reason *")) },
                        modifier = Modifier.fillMaxWidth().testTag("refund_reason_input")
                    )
                    refundErr?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (refundRef.isBlank() || refundReason.isBlank()) {
                            refundErr = str(language, "कृपया रिफंड संदर्भ और कारण दोनों दर्ज करें।", "Enter both refund reference and reason.")
                            return@Button
                        }
                        onRefundDonation(don, refundRef.trim(), refundReason.trim())
                        refundingDonation = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed),
                    modifier = Modifier.testTag("confirm_refund_button")
                ) { Text(str(language, "रिफंड दर्ज करें", "Mark Refunded")) }
            },
            dismissButton = { TextButton(onClick = { refundingDonation = null }) { Text(str(language, "रद्द करें", "Cancel")) } }
        )
    }

    if (showPaymentConfigDialog && session.role == UserRole.ADMIN) {
        AdminPaymentConfigDialog(
            language = language,
            publicPaymentConfig = publicPaymentConfig,
            onSavePublicPaymentConfig = onSavePublicPaymentConfig,
            onSavePublicPaymentConfigAsync = onSavePublicPaymentConfigAsync,
            onDismiss = { showPaymentConfigDialog = false }
        )
    }

    certSponsorship?.let { sp ->
        AlertDialog(
            onDismissRequest = { certSponsorship = null },
            title = { Text(str(language, "गौ-गोद प्रायोजन प्रमाणपत्र", "Cow Sponsorship Certificate"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(GosalaBrand.NAME_HI, fontWeight = FontWeight.Bold, color = ForestGreen)
                    Text(GosalaBrand.SUPPORTING_SLOGAN_HI, style = MaterialTheme.typography.labelSmall, color = Saffron)
                    HorizontalDivider()
                    Text("${str(language, "प्रमाणपत्र क्र.", "Certificate No.")}: ${sp.certificateNumber.ifBlank { "-" }}")
                    Text("${str(language, "प्रायोजक", "Sponsor")}: ${sp.applicantName}")
                    Text("${str(language, "गौवंश", "Cow")}: ${sp.cattleName} (${sp.animalCode})", fontWeight = FontWeight.Bold)
                    Text("${str(language, "सहयोग", "Support")}: ₹${sp.monthlySupportInr.toInt()}/माह × ${sp.durationMonths} माह = ₹${sp.totalSupportInr.toInt()}")
                    Text(
                        text = str(
                            language,
                            "नोट: यह एक सेवा प्रायोजन प्रमाणपत्र है। इससे गाय का कानूनी स्वामित्व हस्तांतरित नहीं होता है।",
                            "Note: This is a care sponsorship certificate and does not transfer legal ownership."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { certSponsorship = null }) { Text(str(language, "बंद करें", "Close")) } }
        )
    }

    editingDonation?.let { don ->
        var editName by remember(don.id) { mutableStateOf(don.donorName) }
        var editPhone by remember(don.id) { mutableStateOf(don.donorPhone) }
        var editCity by remember(don.id) { mutableStateOf(don.donorCity) }
        var editAmount by remember(don.id) { mutableStateOf(don.amountInr.toInt().toString()) }
        var editPurpose by remember(don.id) { mutableStateOf(don.purpose) }
        var editRef by remember(don.id) { mutableStateOf(don.paymentProviderRef) }
        var editCashReceiver by remember(don.id) { mutableStateOf(don.cashReceiverName) }
        var editStatus by remember(don.id) { mutableStateOf(don.paymentStatus) }
        var editErr by remember(don.id) { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingDonation = null },
            title = { Text(str(language, "दान विवरण संपादित करें", "Edit Donation"), fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    editErr?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall) }
                    OutlinedTextField(value = editName, onValueChange = { editName = it; editErr = null }, label = { Text(str(language, "दाता का नाम *", "Donor Name *")) }, singleLine = true)
                    OutlinedTextField(value = editAmount, onValueChange = { editAmount = it; editErr = null }, label = { Text(str(language, "राशि (₹) *", "Amount (₹) *")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(value = editPhone, onValueChange = { editPhone = it }, label = { Text(str(language, "मोबाइल", "Mobile")) }, singleLine = true)
                    OutlinedTextField(value = editCity, onValueChange = { editCity = it }, label = { Text(str(language, "शहर / गाँव", "City / Village")) }, singleLine = true)
                    OutlinedTextField(value = editRef, onValueChange = { editRef = it; editErr = null }, label = { Text(str(language, "UPI UTR / रसीद संदर्भ", "Ref")) }, singleLine = true)
                    if (don.paymentMode == "CASH") {
                        OutlinedTextField(value = editCashReceiver, onValueChange = { editCashReceiver = it }, label = { Text(str(language, "नकद प्राप्तकर्ता नाम", "Cash Receiver Name")) }, singleLine = true)
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("GAU_SEVA" to "गौ सेवा", "GREEN_FODDER" to "हरा चारा", "MEDICAL_CARE" to "चिकित्सा").forEach { (k, l) ->
                            FilterChip(selected = editPurpose == k, onClick = { editPurpose = k }, label = { Text(l) })
                        }
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("PENDING_VERIFICATION", "VERIFIED_SUCCESS", "FAILED").forEach { st ->
                            FilterChip(selected = editStatus == st, onClick = { editStatus = st }, label = { Text(DonationPaymentHelper.statusLabel(st, language == AppLanguage.HINDI), style = MaterialTheme.typography.labelSmall) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amt = editAmount.toDoubleOrNull() ?: 0.0
                        if (editName.isBlank() || amt <= 0.0) {
                            editErr = str(language, "सही नाम व राशि दर्ज करें।", "Enter valid donor name and amount.")
                            return@Button
                        }
                        onUpdateDonation(
                            don.copy(
                                donorName = editName.trim(),
                                donorPhone = editPhone.trim(),
                                donorCity = editCity.trim(),
                                amountInr = amt,
                                purpose = editPurpose,
                                paymentProviderRef = editRef.trim().ifBlank { don.paymentProviderRef },
                                cashReceiverName = if (don.paymentMode == "CASH") editCashReceiver.trim() else don.cashReceiverName,
                                paymentStatus = editStatus
                            )
                        )
                        editingDonation = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                    modifier = Modifier.testTag("donation_edit_save_button")
                ) { Text(str(language, "अपडेट करें", "Update")) }
            },
            dismissButton = { TextButton(onClick = { editingDonation = null }) { Text(str(language, "रद्द करें", "Cancel")) } }
        )
    }

    deletingDonation?.let { don ->
        ConfirmActionDialog(
            title = str(language, "दान रिकॉर्ड हटाएं", "Delete Donation Record"),
            message = str(
                language,
                "क्या आप वाकई ${don.donorName} (₹${don.amountInr.toInt()}) की दान प्रविष्टि हटाना चाहते हैं?",
                "Are you sure you want to delete donation by ${don.donorName} (₹${don.amountInr.toInt()})?"
            ),
            confirmLabel = str(language, "हटाएं", "Delete"),
            cancelLabel = str(language, "रद्द करें", "Cancel"),
            onConfirm = {
                onDeleteDonation(don.id)
                deletingDonation = null
            },
            onDismiss = { deletingDonation = null }
        )
    }

    editingSponsorship?.let { sp ->
        var editApplicant by remember(sp.id) { mutableStateOf(sp.applicantName) }
        var editPhone by remember(sp.id) { mutableStateOf(sp.applicantPhone) }
        var editAddress by remember(sp.id) { mutableStateOf(sp.applicantAddress) }
        var editMonthly by remember(sp.id) { mutableStateOf(sp.monthlySupportInr.toInt().toString()) }
        var editMonths by remember(sp.id) { mutableStateOf(sp.durationMonths.toString()) }
        var editErr by remember(sp.id) { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingSponsorship = null },
            title = { Text(str(language, "गौ-गोद विवरण संपादित करें", "Edit Cow Sponsorship"), fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    editErr?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall) }
                    OutlinedTextField(value = editApplicant, onValueChange = { editApplicant = it; editErr = null }, label = { Text(str(language, "आवेदक का नाम *", "Applicant Name *")) }, singleLine = true)
                    OutlinedTextField(value = editPhone, onValueChange = { editPhone = it; editErr = null }, label = { Text(str(language, "मोबाइल नंबर *", "Phone *")) }, singleLine = true)
                    OutlinedTextField(value = editAddress, onValueChange = { editAddress = it }, label = { Text(str(language, "पता *", "Address *")) })
                    OutlinedTextField(value = editMonthly, onValueChange = { editMonthly = it }, label = { Text(str(language, "मासिक सहयोग (₹)", "Monthly Support (₹)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(value = editMonths, onValueChange = { editMonths = it }, label = { Text(str(language, "अवधि (माह)", "Duration (Months)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val mAmt = editMonthly.toDoubleOrNull() ?: 0.0
                        val mDur = editMonths.toLongOrNull() ?: 0L
                        if (editApplicant.isBlank() || editPhone.trim().length < 6 || mAmt <= 0.0 || mDur < 1L) {
                            editErr = str(language, "कृपया सभी सही विवरण दर्ज करें।", "Enter valid sponsorship details.")
                            return@Button
                        }
                        onUpdateSponsorship(
                            sp.copy(
                                applicantName = editApplicant.trim(),
                                applicantPhone = editPhone.trim(),
                                applicantAddress = editAddress.trim().ifBlank { sp.applicantAddress },
                                monthlySupportInr = mAmt,
                                durationMonths = mDur,
                                totalSupportInr = mAmt * mDur
                            )
                        )
                        editingSponsorship = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                    modifier = Modifier.testTag("sponsorship_edit_save_button")
                ) { Text(str(language, "अपडेट करें", "Update")) }
            },
            dismissButton = { TextButton(onClick = { editingSponsorship = null }) { Text(str(language, "रद्द करें", "Cancel")) } }
        )
    }

    deletingSponsorship?.let { sp ->
        ConfirmActionDialog(
            title = str(language, "गौ-गोद आवेदन हटाएं", "Delete Sponsorship Application"),
            message = str(
                language,
                "क्या आप वाकई ${sp.applicantName} का ${sp.cattleName} हेतु गौ-गोद आवेदन हटाना चाहते हैं?",
                "Are you sure you want to delete sponsorship by ${sp.applicantName} for ${sp.cattleName}?"
            ),
            confirmLabel = str(language, "हटाएं", "Delete"),
            cancelLabel = str(language, "रद्द करें", "Cancel"),
            onConfirm = {
                onDeleteSponsorship(sp.id)
                deletingSponsorship = null
            },
            onDismiss = { deletingSponsorship = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DonationTabContent(
    language: AppLanguage,
    session: UserSession,
    donationsState: DataUiState<List<Donation>>,
    publicPaymentConfig: PublicPaymentConfig,
    isSubmitting: Boolean,
    activeGatewayOrder: GatewayOrderResult?,
    onClearGatewayOrder: () -> Unit,
    onSubmitDonation: (Donation) -> Unit,
    onCreateOnlineDonationOrder: (Donation, String) -> Unit,
    onVerifyOnlineDonationPayment: (String, String, String, String) -> Unit,
    onReportOnlineDonationFailure: (String, String, String, String) -> Unit,
    onReportOnlineDonationCancelled: (String, String, String) -> Unit,
    onCheckOnlineDonationStatus: (String) -> Unit,
    onVerifyDonation: (String, String, String) -> Unit,
    onOpenReceipt: (Donation) -> Unit,
    onEditDonation: (Donation) -> Unit,
    onRefundDonation: (Donation) -> Unit,
    onDeleteDonation: (Donation) -> Unit,
    onOpenPaymentConfig: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val isHindi = language == AppLanguage.HINDI

    var donorName by remember(session.displayName) { mutableStateOf(session.displayName) }
    var donorPhone by remember { mutableStateOf("") }
    var donorEmail by remember(session.email) { mutableStateOf(session.email) }
    var donorCity by remember { mutableStateOf("") }
    var selectedAmount by remember { mutableStateOf("501") }
    var anonymousDonation by remember { mutableStateOf(false) }
    var purpose by remember { mutableStateOf("GAU_SEVA") }
    var paymentMode by remember { mutableStateOf("UPI") }
    var refNote by remember { mutableStateOf("") }
    var cashReceiverName by remember { mutableStateOf("") }
    var clientNonce by remember { mutableStateOf(UUID.randomUUID().toString().take(12)) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var showPrePaymentConfirm by remember { mutableStateOf(false) }
    var pendingConfirmMode by remember { mutableStateOf("RAZORPAY") }
    var pendingConfirmAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    var showCheckoutDialog by remember(activeGatewayOrder?.orderId) { mutableStateOf(false) }
    var gatewayPaymentIdInput by remember(activeGatewayOrder?.orderId) { mutableStateOf("") }
    var gatewaySignatureInput by remember(activeGatewayOrder?.orderId) { mutableStateOf("") }

    var adminStatusFilter by remember { mutableStateOf("ALL") }
    var selectedRangeFilter by remember { mutableStateOf(DonationDateRangeFilter.ALL) }
    var customStartIso by remember { mutableStateOf("") }
    var customEndIso by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var failingDonation by remember { mutableStateOf<Donation?>(null) }

    LaunchedEffect(activeGatewayOrder?.orderId, activeGatewayOrder?.ok) {
        val ord = activeGatewayOrder
        if (ord != null && ord.ok && ord.orderId.isNotBlank() && ord.razorpayKeyId.startsWith("rzp_")) {
            showCheckoutDialog = true
        }
    }

    val canAdd = session.role == UserRole.PUBLIC || session.canAdd(AppModule.DONATIONS)
    val canEdit = session.canEdit(AppModule.DONATIONS)
    val canDelete = session.canDelete(AppModule.DONATIONS)
    val isAdminOrPrivileged = session.role == UserRole.ADMIN || session.hasPermission(AppModule.DONATIONS, CrudAction.VIEW)

    val parsedAmount = selectedAmount.toDoubleOrNull() ?: 0.0
    val upiTxRef = remember(clientNonce) {
        "JBGS" + clientNonce.replace(Regex("[^A-Za-z0-9]"), "").take(10).uppercase()
    }
    val upiPaymentUri = remember(publicPaymentConfig.upiVpa, publicPaymentConfig.upiPayeeName, parsedAmount, purpose, upiTxRef) {
        if (publicPaymentConfig.hasConfiguredUpi() && parsedAmount >= 1.0) {
            DonationPaymentHelper.buildUpiPaymentUri(
                upiVpa = publicPaymentConfig.upiVpa,
                payeeName = publicPaymentConfig.upiPayeeName,
                amountInr = parsedAmount,
                transactionNote = "Jay Bhole Gosala - $purpose",
                transactionRef = upiTxRef
            )
        } else ""
    }
    val upiDisplayQrUri = remember(upiPaymentUri, publicPaymentConfig.upiVpa, publicPaymentConfig.upiPayeeName, purpose, upiTxRef) {
        if (upiPaymentUri.isNotBlank()) {
            upiPaymentUri
        } else if (publicPaymentConfig.hasConfiguredUpi()) {
            DonationPaymentHelper.buildUpiPaymentUri(
                upiVpa = publicPaymentConfig.upiVpa,
                payeeName = publicPaymentConfig.upiPayeeName,
                amountInr = 101.0,
                transactionNote = "Jay Bhole Gosala - $purpose",
                transactionRef = upiTxRef
            )
        } else ""
    }
    val upiQrBitmap = remember(upiDisplayQrUri) {
        if (upiDisplayQrUri.isNotBlank()) {
            runCatching { QrAndExportUtils.generateQrBitmap(upiDisplayQrUri, 420) }.getOrNull()
        } else null
    }

    val allDonations = (donationsState as? DataUiState.Success)?.data.orEmpty()
    val metrics = remember(allDonations) {
        DonationAnalyticsHelper.computeSummary(allDonations, QrAndExportUtils.todayIso())
    }
    val (resolvedStartIso, resolvedEndIso) = remember(selectedRangeFilter, customStartIso, customEndIso) {
        if (selectedRangeFilter == DonationDateRangeFilter.CUSTOM) {
            customStartIso to customEndIso
        } else {
            DonationReportExporter.resolvePresetDateRange(selectedRangeFilter)
        }
    }
    val dateFilteredDonations = remember(allDonations, resolvedStartIso, resolvedEndIso) {
        DonationReportExporter.filterDonationsByDateRange(allDonations, resolvedStartIso, resolvedEndIso)
    }

    LazyColumn(
        modifier = Modifier.testTag("donations_lazy_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        // Trust Banner & Header
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ForestGreen)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_official_goshala_logo),
                        contentDescription = GosalaBrand.NAME_HI,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = str(language, "गौमाता सेवा कोष — सुरक्षित ऑनलाइन दान", "Gau Seva Fund — Secure Online Donation"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = str(
                                language,
                                "आपका हर रुपया निराश्रित गौवंश के चारे, उपचार और सुरक्षित आश्रय में लगता है।",
                                "Every rupee supports destitute cows with clean fodder, vet care, and safe shelter."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.88f)
                        )
                    }
                    if (session.role == UserRole.ADMIN) {
                        IconButton(
                            onClick = onOpenPaymentConfig,
                            modifier = Modifier.testTag("donation_admin_payment_config_btn")
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = str(language, "UPI एवं गेटवे सेटिंग्स", "UPI & Gateway Settings"),
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Admin / Staff KPI Analytics Strip (Total, Today, Month, Year + Status Counts)
        if (isAdminOrPrivileged) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("donation_admin_kpi_card"),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = str(language, "दान कोष सारांश (सत्यापित)", "Donation Summary (Verified)"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = ForestGreen
                            )
                            Text(
                                text = str(language, "लंबित: ${metrics.pendingCount} | असफल: ${metrics.failedCount}", "Pending: ${metrics.pendingCount} | Failed: ${metrics.failedCount}"),
                                style = MaterialTheme.typography.labelSmall,
                                color = Saffron,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DonationKpiTile(
                                label = str(language, "कुल दान", "Total"),
                                value = "₹${metrics.totalVerifiedInr.toLong()}",
                                modifier = Modifier.weight(1f).testTag("kpi_total_donation")
                            )
                            DonationKpiTile(
                                label = str(language, "आज का दान", "Today"),
                                value = "₹${metrics.todayVerifiedInr.toLong()}",
                                modifier = Modifier.weight(1f).testTag("kpi_today_donation")
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DonationKpiTile(
                                label = str(language, "इस माह", "This Month"),
                                value = "₹${metrics.monthVerifiedInr.toLong()}",
                                modifier = Modifier.weight(1f).testTag("kpi_month_donation")
                            )
                            DonationKpiTile(
                                label = str(language, "इस वर्ष", "This Year"),
                                value = "₹${metrics.yearVerifiedInr.toLong()}",
                                modifier = Modifier.weight(1f).testTag("kpi_year_donation")
                            )
                        }
                    }
                }
            }
        }

        if (canAdd) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = str(language, "गौमाता सेवा हेतु दान राशि चुनें", "Choose Donation Amount for Gau Seva"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForestGreen
                        )

                        // Preset amount chips: ₹51, ₹101, ₹251, ₹501, ₹1,001, ₹1,100, ₹2,100
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Donation.UI_PRESET_AMOUNTS.forEach { amt ->
                                val amtStr = amt.toString()
                                val label = if (amt >= 1000L) "₹${amt / 1000},${String.format(java.util.Locale.US, "%03d", amt % 1000)}" else "₹$amt"
                                FilterChip(
                                    selected = selectedAmount == amtStr,
                                    onClick = {
                                        selectedAmount = amtStr
                                        errorMsg = null
                                    },
                                    label = { Text(label, fontWeight = FontWeight.Bold) },
                                    modifier = Modifier.testTag("donation_preset_$amt")
                                )
                            }
                        }

                        OutlinedTextField(
                            value = selectedAmount,
                            onValueChange = { selectedAmount = it; errorMsg = null },
                            label = { Text(str(language, "कस्टम दान राशि (₹) *", "Custom Amount (₹) *")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("donation_amount_input")
                        )

                        // Anonymous Donation Switch
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SoftGoldTint.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = str(language, "गुप्त दान करें (नाम गोपनीय रखें)", "Donate Anonymously"),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = str(language, "रसीद पर आपका नाम 'गुप्त दाता' दिखेगा", "Receipt will show 'Anonymous Donor'"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = anonymousDonation,
                                    onCheckedChange = { anonymousDonation = it; errorMsg = null },
                                    modifier = Modifier.testTag("donation_anonymous_switch")
                                )
                            }
                        }

                        if (!anonymousDonation) {
                            OutlinedTextField(
                                value = donorName,
                                onValueChange = { donorName = it; errorMsg = null },
                                label = { Text(str(language, "दानदाता का नाम (वैकल्पिक)", "Donor Name (Optional)")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("donation_name_input")
                            )
                        }
                        OutlinedTextField(
                            value = donorPhone,
                            onValueChange = { donorPhone = it; errorMsg = null },
                            label = { Text(str(language, "मोबाइल नंबर (वैकल्पिक)", "Mobile Number (Optional)")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("donation_phone_input")
                        )
                        OutlinedTextField(
                            value = donorEmail,
                            onValueChange = { donorEmail = it; errorMsg = null },
                            label = { Text(str(language, "ईमेल पता (वैकल्पिक)", "Email Address (Optional)")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("donation_email_input")
                        )
                        if (!anonymousDonation) {
                            OutlinedTextField(
                                value = donorCity,
                                onValueChange = { donorCity = it },
                                label = { Text(str(language, "शहर / गाँव", "City / Village")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Text(
                            text = str(language, "दान का उद्देश्य:", "Donation Purpose:"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "GAU_SEVA" to str(language, "गौ सेवा", "Gau Seva"),
                                "GREEN_FODDER" to str(language, "हरा चारा", "Green Fodder"),
                                "MEDICAL_CARE" to str(language, "औषधि व उपचार", "Medical Care"),
                                "SHED_MAINTENANCE" to str(language, "गौशाला संचालन", "Gosala Operations"),
                                "SHED_CONSTRUCTION" to str(language, "शेड निर्माण", "Shelter Shed"),
                                "GENERAL" to str(language, "सामान्य दान", "General")
                            ).forEach { (k, l) ->
                                FilterChip(
                                    selected = purpose == k,
                                    onClick = { purpose = k },
                                    label = { Text(l, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("donation_purpose_$k")
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = str(language, "भुगतान माध्यम चुनें:", "Select Payment Method:"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = ForestGreen
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "UPI" to str(language, "UPI / QR कोड", "UPI / QR Code"),
                                "RAZORPAY" to str(language, "ऑनलाइन गेटवे (Razorpay)", "Razorpay Gateway"),
                                "CASH" to str(language, "नकद / गौशाला कार्यालय", "Cash / Office")
                            ).forEach { (mode, lbl) ->
                                FilterChip(
                                    selected = paymentMode == mode,
                                    onClick = {
                                        paymentMode = mode
                                        onClearGatewayOrder()
                                        errorMsg = null
                                    },
                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("donation_mode_$mode")
                                )
                            }
                        }

                        if (!publicPaymentConfig.paymentsEnabled) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SoftRedTint,
                                border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth().testTag("donation_payments_paused_notice")
                            ) {
                                Text(
                                    text = str(
                                        language,
                                        "गौशाला द्वारा दान भुगतान सुविधा अस्थायी रूप से बंद (Paused) की गई है। Admin द्वारा चालू किए जाने के बाद पुनः प्रयास करें।",
                                        "Donation payments are temporarily paused by Admin. Please try again once re-enabled."
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AlertRed,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        } else if (paymentMode == "UPI") {
                            val hasUpiOrQr = publicPaymentConfig.hasOfficialUpiOrQr()
                            val hasUploadedQr = publicPaymentConfig.hasUploadedQrImage()
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (hasUpiOrQr) SoftGreenTint.copy(alpha = 0.6f) else SoftGoldTint.copy(alpha = 0.7f),
                                border = BorderStroke(
                                    1.dp,
                                    if (hasUpiOrQr) ForestGreen.copy(alpha = 0.25f) else Saffron.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (hasUpiOrQr) {
                                        Text(
                                            text = publicPaymentConfig.upiPayeeName.ifBlank { PublicPaymentConfig.DEFAULT_INITIAL_PAYEE_NAME },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = ForestGreen,
                                            modifier = Modifier.testTag("donation_payee_name_text")
                                        )
                                        if (publicPaymentConfig.hasConfiguredUpi()) {
                                            Text(
                                                text = "${str(language, "आधिकारिक UPI ID", "Official UPI ID")}: ${publicPaymentConfig.upiVpa}",
                                                fontWeight = FontWeight.Bold,
                                                color = ForestGreen,
                                                modifier = Modifier.testTag("donation_upi_id_text")
                                            )
                                            Text(
                                                text = "${str(language, "विवरण / संदर्भ", "Ref / Note")}: Jay Bhole Gosala - $purpose ($upiTxRef)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        var uploadedQrLoadFailed by remember(publicPaymentConfig.upiQrImageUrl) {
                                            mutableStateOf(false)
                                        }
                                        if (hasUploadedQr && !uploadedQrLoadFailed) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = Color.White,
                                                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.2f))
                                            ) {
                                                AsyncImage(
                                                    model = publicPaymentConfig.upiQrImageUrl,
                                                    contentDescription = "Goshala Official UPI QR Code",
                                                    contentScale = ContentScale.Fit,
                                                    onSuccess = { uploadedQrLoadFailed = false },
                                                    onError = { uploadedQrLoadFailed = true },
                                                    modifier = Modifier
                                                        .size(190.dp)
                                                        .padding(8.dp)
                                                        .testTag("donation_uploaded_qr_image")
                                                )
                                            }
                                            Text(
                                                text = str(language, "आधिकारिक अपलोड किया गया UPI QR कोड", "Official Uploaded UPI QR Code"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ForestGreen,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        } else if (publicPaymentConfig.isInitialKotakQrActive()) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = Color.White,
                                                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f))
                                            ) {
                                                Image(
                                                    painter = painterResource(R.drawable.img_initial_kotak_811_qr),
                                                    contentDescription = "Kotak 811 Official Initial UPI QR Code",
                                                    contentScale = ContentScale.Fit,
                                                    modifier = Modifier
                                                        .size(210.dp)
                                                        .padding(6.dp)
                                                        .testTag("donation_initial_kotak_qr_image")
                                                )
                                            }
                                            Text(
                                                text = str(
                                                    language,
                                                    "Kotak 811 आधिकारिक प्रारंभिक QR • Lovkush Singh Baghel",
                                                    "Kotak 811 Official Initial QR • Lovkush Singh Baghel"
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ForestGreen,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        } else {
                                            if (hasUploadedQr && uploadedQrLoadFailed) {
                                                Text(
                                                    text = str(
                                                        language,
                                                        "अपलोड की गई QR फोटो अभी लोड नहीं हो सकी; नीचे दिए गए UPI QR / UPI ID से भुगतान करें।",
                                                        "Uploaded QR photo could not be loaded right now; use generated UPI QR / UPI ID below."
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Saffron
                                                )
                                            }
                                            upiQrBitmap?.let { bmp ->
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "Goshala UPI QR Code",
                                                    modifier = Modifier
                                                        .size(170.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(Color.White)
                                                        .padding(6.dp)
                                                        .testTag("donation_upi_qr_image")
                                                )
                                            }
                                        }
                                        val bankShareSummary = remember(publicPaymentConfig) {
                                            if (!publicPaymentConfig.hasAnyBankInfo()) "" else buildString {
                                                appendLine("${str(language, "बैंक खाता विवरण", "Bank Details")}:")
                                                if (publicPaymentConfig.bankAccountHolderName.isNotBlank()) appendLine(publicPaymentConfig.bankAccountHolderName)
                                                if (publicPaymentConfig.bankName.isNotBlank()) appendLine(publicPaymentConfig.bankName)
                                                if (publicPaymentConfig.bankAccountNumber.isNotBlank()) appendLine("A/C: ${publicPaymentConfig.bankAccountNumber}")
                                                if (publicPaymentConfig.bankIfscCode.isNotBlank()) append("IFSC: ${publicPaymentConfig.bankIfscCode}")
                                            }.trim()
                                        }
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (publicPaymentConfig.hasConfiguredUpi()) {
                                                OutlinedButton(
                                                    onClick = {
                                                        clipboardManager.setText(AnnotatedString(publicPaymentConfig.upiVpa))
                                                        Toast.makeText(
                                                            context,
                                                            str(language, "UPI ID कॉपी हो गई", "UPI ID copied"),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    },
                                                    modifier = Modifier.testTag("donation_copy_upi_btn")
                                                ) {
                                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(str(language, "UPI कॉपी करें", "Copy UPI"))
                                                }
                                            }
                                            if (upiPaymentUri.isNotBlank()) {
                                                Button(
                                                    onClick = {
                                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(upiPaymentUri))
                                                        runCatching { context.startActivity(intent) }
                                                            .onFailure {
                                                                Toast.makeText(
                                                                    context,
                                                                    str(language, "कोई UPI ऐप नहीं मिला — ऊपर QR स्कैन करें", "No UPI app found — scan QR above"),
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                            }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                    modifier = Modifier.testTag("donation_open_upi_app_btn")
                                                ) {
                                                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(str(language, "UPI ऐप खोलें", "Open UPI App"))
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    coroutineScope.launch {
                                                        val bmp = QrAndExportUtils.loadDonationQrBitmapForExport(
                                                            context = context,
                                                            uploadedQrUrl = publicPaymentConfig.upiQrImageUrl,
                                                            fallbackUpiUri = upiPaymentUri
                                                        )
                                                        if (bmp != null) {
                                                            val res = QrAndExportUtils.saveDonationQrBitmap(context, bmp)
                                                            Toast.makeText(
                                                                context,
                                                                if (res.isSuccess) str(language, "QR कोड फोटो सहेजी गई", "QR Code saved to device")
                                                                else str(language, "QR कोड सहेजने में त्रुटि", "Unable to save QR Code"),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        } else {
                                                            Toast.makeText(
                                                                context,
                                                                str(language, "QR कोड उपलब्ध नहीं है", "QR Code unavailable"),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.testTag("donation_download_qr_btn")
                                            ) {
                                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(str(language, "QR डाउनलोड", "Download QR"))
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    coroutineScope.launch {
                                                        val bmp = QrAndExportUtils.loadDonationQrBitmapForExport(
                                                            context = context,
                                                            uploadedQrUrl = publicPaymentConfig.upiQrImageUrl,
                                                            fallbackUpiUri = upiPaymentUri
                                                        )
                                                        if (bmp != null) {
                                                            QrAndExportUtils.shareDonationQrBitmap(
                                                                context = context,
                                                                bitmap = bmp,
                                                                payeeName = publicPaymentConfig.upiPayeeName,
                                                                upiVpa = publicPaymentConfig.upiVpa,
                                                                bankSummary = bankShareSummary,
                                                                language = language
                                                            )
                                                        } else {
                                                            Toast.makeText(
                                                                context,
                                                                str(language, "QR कोड शेयर करने के लिए उपलब्ध नहीं है", "QR Code unavailable to share"),
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.testTag("donation_share_qr_btn")
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(str(language, "QR शेयर करें", "Share QR"))
                                            }
                                        }
                                        Text(
                                            text = str(
                                                language,
                                                "भुगतान सुरक्षा: Static UPI QR भुगतान Gateway/Webhook से स्वतः सत्यापित नहीं होते। कृपया भुगतान के बाद नीचे 6+ अक्षरों/अंकों की वास्तविक UTR / ट्रांजेक्शन संदर्भ संख्या दर्ज करें — Admin Bank/UPI Statement से मिलान के बाद ही भुगतान Verified (VERIFIED_SUCCESS) होगा और रसीद बनेगी।",
                                                "Payment Security: Static UPI QR payments cannot auto-verify via Gateway/Webhook. Enter your real 6+ char UTR / Reference below — receipts are generated only after Admin verifies against Bank/UPI Statement (VERIFIED_SUCCESS)."
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Text(
                                            text = str(
                                                language,
                                                "गौशाला द्वारा आधिकारिक UPI ID या QR कोड अभी सेट नहीं किया गया है। जब तक Admin इसे सेट नहीं करते, तब तक UPI भुगतान व सबमिशन बंद है। आप नकद / कार्यालय विकल्प चुन सकते हैं।",
                                                "Official Goshala UPI ID or QR Code is not configured yet. UPI payment and submission are blocked until Admin configures it. You may select Cash / Office meanwhile."
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Saffron,
                                            modifier = Modifier.testTag("donation_upi_not_configured")
                                        )
                                        if (session.role == UserRole.ADMIN) {
                                            Button(
                                                onClick = onOpenPaymentConfig,
                                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                modifier = Modifier.testTag("donation_setup_upi_shortcut_btn")
                                            ) {
                                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(str(language, "अभी दान भुगतान सेटिंग्स खोलें", "Configure Payment Settings"))
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (paymentMode == "RAZORPAY") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SoftGoldTint.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, Saffron.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val isGatewayReady = publicPaymentConfig.hasConfiguredRazorpay()
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = str(
                                                language,
                                                "Razorpay सर्वर सत्यापित ऑर्डर",
                                                "Server-Verified Razorpay Order"
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = ForestGreen
                                        )
                                        if (isGatewayReady) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (publicPaymentConfig.isTestRazorpayMode()) SoftGoldTint else SoftGreenTint,
                                                modifier = Modifier.semantics(mergeDescendants = true) {}.testTag("razorpay_mode_badge")
                                            ) {
                                                Text(
                                                    text = if (publicPaymentConfig.isTestRazorpayMode()) {
                                                        str(language, "Test मोड", "Test Mode")
                                                    } else {
                                                        str(language, "Live मोड", "Live Mode")
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (publicPaymentConfig.isTestRazorpayMode()) Saffron else GoshalaGreen,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (!isGatewayReady) {
                                        Text(
                                            text = str(
                                                language,
                                                "ऑनलाइन पेमेंट गेटवे (Razorpay) अभी सुरक्षित रूप से बंद (Disabled) है। Admin सेटिंग्स व Firebase Secret Manager में Razorpay Credentials सेट होने के बाद यह सक्रिय होगा — तब तक UPI (सेट होने पर) या कार्यालय नकद माध्यम का उपयोग करें।",
                                                "Razorpay Payment Gateway is safely disabled until valid Public Key ID and server Secret Manager credentials are configured. Please use UPI or Cash/Office meanwhile."
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Saffron,
                                            modifier = Modifier.testTag("razorpay_disabled_notice")
                                        )
                                        if (session.role == UserRole.ADMIN) {
                                            OutlinedButton(
                                                onClick = onOpenPaymentConfig,
                                                modifier = Modifier.testTag("donation_setup_rzp_shortcut_btn")
                                            ) {
                                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(str(language, "Razorpay / UPI सेटिंग्स खोलें", "Open Payment Settings"))
                                            }
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            if (!isGatewayReady) return@Button
                                            val err = DonationPaymentHelper.validateDonationInput(
                                                amountInr = parsedAmount,
                                                donorName = donorName,
                                                donorPhone = donorPhone,
                                                donorEmail = donorEmail,
                                                anonymous = anonymousDonation,
                                                isHindi = isHindi,
                                                requireDonorName = false
                                            )
                                            if (err != null) {
                                                errorMsg = err
                                                return@Button
                                            }
                                            errorMsg = null
                                            val resolvedName = when {
                                                anonymousDonation -> "गुप्त दाता / Anonymous Donor"
                                                donorName.isNotBlank() -> donorName.trim()
                                                else -> if (isHindi) "गौसेवक" else "Donor"
                                            }
                                            val key = DonationPaymentHelper.buildIdempotencyKey(
                                                uid = session.uid,
                                                amountInr = parsedAmount,
                                                purpose = purpose,
                                                clientNonce = clientNonce
                                            )
                                            val gatewayDonation = Donation(
                                                donorName = resolvedName,
                                                donorPhone = donorPhone.trim(),
                                                donorEmail = donorEmail.trim(),
                                                donorCity = if (anonymousDonation) "" else donorCity.trim(),
                                                anonymous = anonymousDonation,
                                                purpose = purpose,
                                                amountInr = parsedAmount,
                                                paymentMode = "RAZORPAY",
                                                idempotencyKey = key
                                            )
                                            pendingConfirmMode = "RAZORPAY"
                                            pendingConfirmAction = {
                                                onCreateOnlineDonationOrder(gatewayDonation, key)
                                                clientNonce = UUID.randomUUID().toString().take(12)
                                            }
                                            showPrePaymentConfirm = true
                                        },
                                        enabled = isGatewayReady && !isSubmitting,
                                        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                        modifier = Modifier.fillMaxWidth().testTag("create_razorpay_order_btn")
                                    ) {
                                        Text(
                                            str(
                                                language,
                                                if (isGatewayReady) "Razorpay से अभी भुगतान करें" else "पेमेंट गेटवे निष्क्रिय (Credentials प्रतीक्षारत)",
                                                if (isGatewayReady) "Pay Securely with Razorpay" else "Payment Gateway Disabled"
                                            )
                                        )
                                    }

                                    activeGatewayOrder?.let { orderRes ->
                                        if (!orderRes.ok) {
                                            Text(
                                                text = orderRes.message,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = AlertRed
                                            )
                                        } else {
                                            Text(
                                                text = "Order ID: ${orderRes.orderId} • ${orderRes.receiptNumber}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = GoshalaGreen
                                            )
                                            DonationDynamicQrAndStatusCard(
                                                language = language,
                                                orderResult = orderRes,
                                                isSubmitting = isSubmitting,
                                                onCheckStatus = onCheckOnlineDonationStatus
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = { showCheckoutDialog = true },
                                                    colors = ButtonDefaults.buttonColors(containerColor = Saffron),
                                                    modifier = Modifier.weight(1f).testTag("open_razorpay_checkout_btn")
                                                ) {
                                                    Text(str(language, "Razorpay विंडो खोलें", "Open Checkout"))
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        onReportOnlineDonationCancelled(
                                                            orderRes.donationId,
                                                            orderRes.orderId,
                                                            str(language, "दाता द्वारा भुगतान रद्द किया गया", "Payment cancelled by donor")
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1f).testTag("cancel_razorpay_order_btn")
                                                ) {
                                                    Text(str(language, "रद्द करें", "Cancel"), color = AlertRed)
                                                }
                                            }
                                            if (orderRes.checkoutUrl.startsWith("https://")) {
                                                OutlinedButton(
                                                    onClick = {
                                                        runCatching {
                                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(orderRes.checkoutUrl)))
                                                        }
                                                    },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(str(language, "ब्राउज़र में Razorpay चेकआउट खोलें", "Open Checkout in Browser"))
                                                }
                                            }
                                            if (session.role == UserRole.ADMIN) {
                                                OutlinedTextField(
                                                    value = gatewayPaymentIdInput,
                                                    onValueChange = { gatewayPaymentIdInput = it },
                                                    label = { Text("Razorpay Payment ID (pay_...)") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                OutlinedTextField(
                                                    value = gatewaySignatureInput,
                                                    onValueChange = { gatewaySignatureInput = it },
                                                    label = { Text("Razorpay Signature") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                Button(
                                                    onClick = {
                                                        if (gatewayPaymentIdInput.isNotBlank() && gatewaySignatureInput.isNotBlank()) {
                                                            onVerifyOnlineDonationPayment(
                                                                orderRes.donationId,
                                                                orderRes.orderId,
                                                                gatewayPaymentIdInput.trim(),
                                                                gatewaySignatureInput.trim()
                                                            )
                                                        }
                                                    },
                                                    enabled = !isSubmitting && gatewayPaymentIdInput.isNotBlank() && gatewaySignatureInput.isNotBlank(),
                                                    colors = ButtonDefaults.buttonColors(containerColor = GoshalaGreen),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(str(language, "सर्वर से भुगतान सत्यापित करें", "Verify Payment with Server"))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (paymentMode == "CASH") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SoftGreenTint.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = str(
                                        language,
                                        "नकद / कार्यालय दान हेतु नीचे गौशाला की मैन्युअल रसीद संख्या और नकद प्राप्तकर्ता का नाम दर्ज करें। Admin सत्यापन के बाद ही डिजिटल PDF रसीद अनलॉक होगी।",
                                        "For Cash / Office donations, enter the manual receipt number and cash receiver's name below. Digital PDF receipt unlocks after Admin verification."
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DarkText,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (publicPaymentConfig.paymentsEnabled && publicPaymentConfig.hasAnyBankInfo()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SoftGreenTint.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth().testTag("donation_bank_details_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = str(language, "आधिकारिक बैंक खाता विवरण (NEFT / IMPS / RTGS)", "Official Goshala Bank Account Details"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = ForestGreen
                                    )
                                    if (publicPaymentConfig.bankAccountHolderName.isNotBlank()) {
                                        Text(
                                            text = "${str(language, "खाता धारक", "Account Holder")}: ${publicPaymentConfig.bankAccountHolderName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = DarkText
                                        )
                                    }
                                    if (publicPaymentConfig.bankName.isNotBlank()) {
                                        Text(
                                            text = "${str(language, "बैंक का नाम", "Bank Name")}: ${publicPaymentConfig.bankName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = DarkText
                                        )
                                    }
                                    if (publicPaymentConfig.bankAccountNumber.isNotBlank()) {
                                        Text(
                                            text = "${str(language, "खाता संख्या", "Account No.")}: ${publicPaymentConfig.bankAccountNumber}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = ForestGreen
                                        )
                                    }
                                    if (publicPaymentConfig.bankIfscCode.isNotBlank()) {
                                        Text(
                                            text = "IFSC: ${publicPaymentConfig.bankIfscCode}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = ForestGreen
                                        )
                                    }
                                    if (publicPaymentConfig.bankBranch.isNotBlank()) {
                                        Text(
                                            text = "${str(language, "शाखा", "Branch")}: ${publicPaymentConfig.bankBranch}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        if (publicPaymentConfig.bankAccountNumber.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = {
                                                    clipboardManager.setText(AnnotatedString(publicPaymentConfig.bankAccountNumber))
                                                    Toast.makeText(
                                                        context,
                                                        str(language, "खाता संख्या कॉपी हो गई", "Account number copied"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.testTag("donation_copy_account_btn")
                                            ) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(str(language, "खाता सं. कॉपी", "Copy A/C"))
                                            }
                                        }
                                        if (publicPaymentConfig.bankIfscCode.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = {
                                                    clipboardManager.setText(AnnotatedString(publicPaymentConfig.bankIfscCode))
                                                    Toast.makeText(
                                                        context,
                                                        str(language, "IFSC कोड कॉपी हो गया", "IFSC copied"),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.testTag("donation_copy_ifsc_btn")
                                            ) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(str(language, "IFSC कॉपी", "Copy IFSC"))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (paymentMode == "RAZORPAY") {
                            errorMsg?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("donation_form_error")) }
                        }
                    }
                }
            }

            if (paymentMode != "RAZORPAY" && publicPaymentConfig.paymentsEnabled) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val canShowManualOrUpiFields =
                                (paymentMode == "CASH") || (paymentMode == "UPI" && publicPaymentConfig.hasOfficialUpiOrQr())

                            if (canShowManualOrUpiFields) {
                                OutlinedTextField(
                                    value = refNote,
                                    onValueChange = { refNote = it; errorMsg = null },
                                    label = {
                                        Text(
                                            str(
                                                language,
                                                if (paymentMode == "UPI") "UPI / बैंक UTR संदर्भ नंबर *" else "मैन्युअल रसीद संख्या *",
                                                if (paymentMode == "UPI") "UPI / Bank UTR Ref *" else "Manual Receipt Number *"
                                            )
                                        )
                                    },
                                    placeholder = {
                                        Text(if (paymentMode == "UPI") "उदा. 432198765432" else "उदा. REC-104")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("donation_ref_input")
                                )
                                if (paymentMode == "CASH") {
                                    OutlinedTextField(
                                        value = cashReceiverName,
                                        onValueChange = { cashReceiverName = it; errorMsg = null },
                                        label = { Text(str(language, "नकद प्राप्तकर्ता का नाम *", "Cash Receiver Name *")) },
                                        placeholder = { Text(str(language, "उदा. गौशाला कार्यालय / मुनीम जी", "e.g. Office Cashier")) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().testTag("donation_cash_receiver_input")
                                    )
                                }
                            }

                            errorMsg?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("donation_form_error")) }

                            if (paymentMode == "UPI" && !publicPaymentConfig.hasOfficialUpiOrQr()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = SoftRedTint,
                                    modifier = Modifier.fillMaxWidth().testTag("donation_upi_submit_blocked_notice")
                                ) {
                                    Text(
                                        text = str(
                                            language,
                                            "UPI भुगतान सबमिट करने के लिए पहले आधिकारिक UPI ID या QR कोड सेट होना आवश्यक है।",
                                            "Official UPI ID or QR Code must be configured before submitting a UPI donation."
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AlertRed,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                fun validateAndBuildManualDonation(): Donation? {
                                    val err = DonationPaymentHelper.validateDonationInput(
                                        amountInr = parsedAmount,
                                        donorName = donorName,
                                        donorPhone = donorPhone,
                                        donorEmail = donorEmail,
                                        anonymous = anonymousDonation,
                                        isHindi = isHindi,
                                        requireDonorName = false
                                    ) ?: if (paymentMode == "UPI") {
                                        DonationPaymentHelper.validateUpiUtr(refNote, isHindi)
                                    } else {
                                        DonationPaymentHelper.validateCashDonationInput(refNote, cashReceiverName, isHindi)
                                    }
                                    if (err != null) {
                                        errorMsg = err
                                        return null
                                    }
                                    errorMsg = null
                                    val resolvedName = when {
                                        anonymousDonation -> "गुप्त दाता / Anonymous Donor"
                                        donorName.isNotBlank() -> donorName.trim()
                                        else -> if (isHindi) "गौसेवक" else "Donor"
                                    }
                                    val key = DonationPaymentHelper.buildIdempotencyKey(
                                        uid = session.uid,
                                        amountInr = parsedAmount,
                                        purpose = purpose,
                                        clientNonce = clientNonce
                                    )
                                    return Donation(
                                        donorName = resolvedName,
                                        donorPhone = donorPhone.trim(),
                                        donorEmail = donorEmail.trim(),
                                        donorCity = if (anonymousDonation) "" else donorCity.trim(),
                                        anonymous = anonymousDonation,
                                        purpose = purpose,
                                        amountInr = parsedAmount,
                                        paymentMode = paymentMode,
                                        paymentProviderRef = refNote.trim(),
                                        cashReceiverName = if (paymentMode == "CASH") cashReceiverName.trim() else "",
                                        idempotencyKey = key
                                    )
                                }

                                fun dispatchManualDonation(don: Donation) {
                                    onSubmitDonation(don)
                                    clientNonce = UUID.randomUUID().toString().take(12)
                                    refNote = ""
                                    cashReceiverName = ""
                                }

                                OutlinedButton(
                                    onClick = {
                                        val don = validateAndBuildManualDonation() ?: return@OutlinedButton
                                        pendingConfirmMode = paymentMode
                                        pendingConfirmAction = { dispatchManualDonation(don) }
                                        showPrePaymentConfirm = true
                                    },
                                    enabled = !isSubmitting,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("review_donation_before_submit_btn")
                                ) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp), tint = ForestGreen)
                                    Spacer(Modifier.width(6.dp))
                                    Text(str(language, "विवरण की समीक्षा व पुष्टि करें", "Review & Confirm Details"), color = ForestGreen)
                                }

                                Button(
                                    onClick = {
                                        val don = validateAndBuildManualDonation() ?: return@Button
                                        dispatchManualDonation(don)
                                    },
                                    enabled = !isSubmitting,
                                    modifier = Modifier.fillMaxWidth().testTag("submit_donation_button"),
                                    colors = ButtonDefaults.buttonColors(containerColor = Saffron)
                                ) {
                                    Icon(Icons.Default.VolunteerActivism, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        str(
                                            language,
                                            if (paymentMode == "UPI") "UPI दान विवरण दर्ज करें" else "नकद दान विवरण दर्ज करें",
                                            if (paymentMode == "UPI") "Submit UPI Donation" else "Submit Cash Donation"
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("donations_view_only_banner"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SoftGoldTint)
                ) {
                    Text(
                        text = str(
                            language,
                            "आपके खाते को दान रिकॉर्ड केवल देखने (View Only) की अनुमति है। जोड़ने/संपादन/हटाने हेतु प्रशासक से अनुमति लें।",
                            "Your account has View-Only permission for Donations. Contact Admin for Add/Edit/Delete access."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = DarkText,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // Donation History Heading + Filter Bar
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    str(language, "दान इतिहास व डिजिटल रसीदें", "Donation History & Receipts"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (isAdminOrPrivileged && allDonations.isNotEmpty()) {
                    DonationDateRangeAndExportCard(
                        language = language,
                        selectedRangeFilter = selectedRangeFilter,
                        customStartIso = customStartIso,
                        customEndIso = customEndIso,
                        filteredDonations = dateFilteredDonations,
                        includeContactInExport = session.role == UserRole.ADMIN,
                        onSelectRangeFilter = { selectedRangeFilter = it },
                        onCustomStartChange = { customStartIso = it },
                        onCustomEndChange = { customEndIso = it }
                    )
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        placeholder = { Text(str(language, "नाम, रसीद क्र. या Payment ID खोजें", "Search donor, receipt or payment ID")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val filterItems = listOf(
                            "ALL" to str(language, "सभी (${dateFilteredDonations.size})", "All (${dateFilteredDonations.size})"),
                            "PENDING_VERIFICATION" to "${DonationPaymentHelper.statusLabel("PENDING_VERIFICATION", isHindi)} (${metrics.pendingCount})",
                            "VERIFIED_SUCCESS" to "${DonationPaymentHelper.statusLabel("VERIFIED_SUCCESS", isHindi)} (${metrics.verifiedCount})",
                            "FAILED" to "${DonationPaymentHelper.statusLabel("FAILED", isHindi)} (${metrics.failedCount})",
                            "CANCELLED" to "${DonationPaymentHelper.statusLabel("CANCELLED", isHindi)} (${metrics.cancelledCount})",
                            "REFUNDED" to "${DonationPaymentHelper.statusLabel("REFUNDED", isHindi)} (${metrics.refundedCount})"
                        )
                        filterItems.forEach { (key, lbl) ->
                            FilterChip(
                                selected = adminStatusFilter == key,
                                onClick = { adminStatusFilter = key },
                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("donation_filter_$key")
                            )
                        }
                    }
                }
            }
        }

        when (donationsState) {
            is DataUiState.Loading -> item { CircularProgressIndicator(color = ForestGreen) }
            is DataUiState.Error -> item { EmptyStateCard(Icons.Default.ErrorOutline, "Error", donationsState.message) }
            is DataUiState.Success -> {
                val baseList = if (isAdminOrPrivileged) dateFilteredDonations else donationsState.data
                val filtered = baseList.filter { don ->
                    val statusMatch = adminStatusFilter == "ALL" || don.paymentStatus == adminStatusFilter
                    val q = searchQuery.trim()
                    val queryMatch = q.isBlank() ||
                        don.donorName.contains(q, ignoreCase = true) ||
                        don.receiptNumber.contains(q, ignoreCase = true) ||
                        don.paymentProviderRef.contains(q, ignoreCase = true) ||
                        don.paymentId.contains(q, ignoreCase = true) ||
                        don.orderId.contains(q, ignoreCase = true) ||
                        don.cashReceiverName.contains(q, ignoreCase = true)
                    statusMatch && queryMatch
                }
                if (filtered.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.AutoMirrored.Filled.ReceiptLong,
                            title = str(language, "अभी कोई दान रिकॉर्ड नहीं", "No donation records yet"),
                            subtitle = str(language, "दान विवरण यहाँ प्रदर्शित होंगे।", "Donation records will appear here.")
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { don ->
                        val statusColor = when (don.paymentStatus) {
                            "VERIFIED_SUCCESS" -> GoshalaGreen
                            "FAILED", "REFUNDED", "CANCELLED" -> AlertRed
                            else -> Saffron
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth().testTag("donation_card_${don.id}"),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${don.displayDonorName(isHindi)} — ₹${don.amountInr.toLong()}",
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = DonationPaymentHelper.statusLabel(don.paymentStatus, isHindi),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = "${don.receiptNumber.ifBlank { "-" }} • ${don.purpose} • ${DonationPaymentHelper.modeLabel(don.paymentMode.ifBlank { "UPI" }, isHindi)} • ${don.dateStr}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val paymentRef = don.paymentId.ifBlank { don.paymentProviderRef }
                                if (paymentRef.isNotBlank()) {
                                    Text(
                                        text = "${str(language, "भुगतान संदर्भ / UTR", "Payment Ref / UTR")}: $paymentRef",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (don.orderId.isNotBlank()) {
                                    Text(
                                        text = "Order ID: ${don.orderId}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (don.paymentMode == "CASH" && don.cashReceiverName.isNotBlank()) {
                                    Text(
                                        text = "${str(language, "नकद प्राप्तकर्ता", "Cash Receiver")}: ${don.cashReceiverName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (don.failureReason.isNotBlank()) {
                                    Text(
                                        text = "${str(language, "असफलता कारण", "Failure Reason")}: ${don.failureReason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AlertRed
                                    )
                                }
                                if (don.refundRef.isNotBlank()) {
                                    Text(
                                        text = "${str(language, "रिफंड संदर्भ", "Refund Ref")}: ${don.refundRef}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AlertRed
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { onOpenReceipt(don) },
                                        modifier = Modifier.testTag("donation_receipt_btn_${don.id}")
                                    ) {
                                        Text(str(language, "रसीद देखें", "Receipt"))
                                    }
                                    if (canEdit && don.paymentStatus == "PENDING_VERIFICATION") {
                                        Button(
                                            onClick = { onVerifyDonation(don.id, "VERIFIED_SUCCESS", "") },
                                            colors = ButtonDefaults.buttonColors(containerColor = GoshalaGreen),
                                            modifier = Modifier.testTag("donation_verify_${don.id}")
                                        ) { Text(str(language, "सत्यापित करें", "Verify")) }
                                        TextButton(
                                            onClick = { failingDonation = don },
                                            colors = ButtonDefaults.textButtonColors(contentColor = AlertRed),
                                            modifier = Modifier.testTag("donation_fail_${don.id}")
                                        ) { Text(str(language, "असफल", "Failed")) }
                                    }
                                    if (session.role == UserRole.ADMIN && don.paymentStatus == "VERIFIED_SUCCESS") {
                                        OutlinedButton(
                                            onClick = { onRefundDonation(don) },
                                            modifier = Modifier.testTag("donation_refund_${don.id}")
                                        ) {
                                            Text(str(language, "रिफंड", "Refund"), color = AlertRed)
                                        }
                                    }
                                    if (canEdit) {
                                        IconButton(
                                            onClick = { onEditDonation(don) },
                                            modifier = Modifier.testTag("donation_edit_${don.id}")
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = str(language, "संपादित करें", "Edit"), tint = ForestGreen)
                                        }
                                    }
                                    if (canDelete) {
                                        IconButton(
                                            onClick = { onDeleteDonation(don) },
                                            modifier = Modifier.testTag("donation_delete_${don.id}")
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = str(language, "हटाएं", "Delete"), tint = AlertRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrePaymentConfirm) {
        DonationPrePaymentConfirmDialog(
            language = language,
            amountInr = parsedAmount,
            donorName = donorName,
            donorPhone = donorPhone,
            anonymous = anonymousDonation,
            purpose = purpose,
            paymentMode = pendingConfirmMode,
            onConfirm = {
                showPrePaymentConfirm = false
                pendingConfirmAction?.invoke()
                pendingConfirmAction = null
            },
            onDismiss = {
                showPrePaymentConfirm = false
                pendingConfirmAction = null
            }
        )
    }

    if (showCheckoutDialog && activeGatewayOrder != null && activeGatewayOrder.ok) {
        RazorpayStandardCheckoutDialog(
            language = language,
            orderResult = activeGatewayOrder,
            donorName = if (anonymousDonation) "गुप्त दाता / Anonymous Donor" else donorName.trim().ifBlank { "गौसेवक / Donor" },
            donorEmail = donorEmail.trim(),
            donorPhone = donorPhone.trim(),
            purpose = purpose,
            onPaymentSuccess = { ordId, payId, sig ->
                showCheckoutDialog = false
                onVerifyOnlineDonationPayment(activeGatewayOrder.donationId, ordId, payId, sig)
            },
            onPaymentFailed = { errMsg ->
                showCheckoutDialog = false
                onReportOnlineDonationFailure(activeGatewayOrder.donationId, activeGatewayOrder.orderId, "", errMsg)
            },
            onDismiss = {
                showCheckoutDialog = false
            }
        )
    }

    failingDonation?.let { don ->
        var failReason by remember(don.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { failingDonation = null },
            title = { Text(str(language, "दान असफल चिह्नित करें", "Mark Donation Failed"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${don.displayDonorName(isHindi)} • ₹${don.amountInr.toLong()}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = failReason,
                        onValueChange = { failReason = it },
                        label = { Text(str(language, "असफलता का कारण (वैकल्पिक)", "Failure Reason (Optional)")) },
                        placeholder = { Text(str(language, "उदा. UTR मेल नहीं खाया", "e.g. UTR mismatch")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("donation_fail_reason_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onVerifyDonation(don.id, "FAILED", failReason.trim())
                        failingDonation = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertRed),
                    modifier = Modifier.testTag("donation_fail_confirm_btn")
                ) { Text(str(language, "असफल चिह्नित करें", "Mark Failed")) }
            },
            dismissButton = {
                TextButton(onClick = { failingDonation = null }) { Text(str(language, "रद्द करें", "Cancel")) }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminPaymentConfigDialog(
    language: AppLanguage,
    publicPaymentConfig: PublicPaymentConfig,
    onSavePublicPaymentConfig: (PublicPaymentConfig) -> Unit,
    onDismiss: () -> Unit,
    onSavePublicPaymentConfigAsync: (suspend (PublicPaymentConfig) -> Result<Unit>)? = null
) {
    val coroutineScope = rememberCoroutineScope()
    var hasLocalEdits by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    var cfgPaymentsEnabled by remember { mutableStateOf(publicPaymentConfig.paymentsEnabled) }
    var cfgBankHolder by remember { mutableStateOf(publicPaymentConfig.bankAccountHolderName) }
    var cfgBankName by remember { mutableStateOf(publicPaymentConfig.bankName) }
    var cfgBankAccount by remember { mutableStateOf(publicPaymentConfig.bankAccountNumber) }
    var cfgBankIfsc by remember { mutableStateOf(publicPaymentConfig.bankIfscCode) }
    var cfgBankBranch by remember { mutableStateOf(publicPaymentConfig.bankBranch) }
    var cfgVpa by remember { mutableStateOf(publicPaymentConfig.upiVpa) }
    var cfgPayee by remember { mutableStateOf(publicPaymentConfig.upiPayeeName) }
    var cfgQrUrl by remember { mutableStateOf(publicPaymentConfig.upiQrImageUrl) }
    var cfgQrStoragePath by remember { mutableStateOf(publicPaymentConfig.upiQrStoragePath) }
    var cfgRzpEnabled by remember { mutableStateOf(publicPaymentConfig.razorpayEnabled) }
    var cfgRzpKey by remember { mutableStateOf(publicPaymentConfig.razorpayKeyId) }
    var cfgFuncUrl by remember { mutableStateOf(publicPaymentConfig.functionsBaseUrl) }
    var cfgErr by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(publicPaymentConfig) {
        if (!hasLocalEdits && !isSaving) {
            cfgPaymentsEnabled = publicPaymentConfig.paymentsEnabled
            cfgBankHolder = publicPaymentConfig.bankAccountHolderName
            cfgBankName = publicPaymentConfig.bankName
            cfgBankAccount = publicPaymentConfig.bankAccountNumber
            cfgBankIfsc = publicPaymentConfig.bankIfscCode
            cfgBankBranch = publicPaymentConfig.bankBranch
            cfgVpa = publicPaymentConfig.upiVpa
            cfgPayee = publicPaymentConfig.upiPayeeName
            cfgQrUrl = publicPaymentConfig.upiQrImageUrl
            cfgQrStoragePath = publicPaymentConfig.upiQrStoragePath
            cfgRzpEnabled = publicPaymentConfig.razorpayEnabled
            cfgRzpKey = publicPaymentConfig.razorpayKeyId
            cfgFuncUrl = publicPaymentConfig.functionsBaseUrl
        }
    }

    val qrPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { pickedUri ->
        if (pickedUri != null) {
            hasLocalEdits = true
            cfgQrUrl = pickedUri.toString()
            cfgQrStoragePath = ""
            cfgErr = null
        }
    }

    val cleanKey = cfgRzpKey.trim()
    val keyLooksValid = PublicPaymentConfig.RZP_KEY_REGEX.matches(cleanKey)
    val isTestKey = cleanKey.startsWith("rzp_test_")

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                str(language, "दान भुगतान सेटिंग्स", "Donation Payment Settings"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SoftGoldTint.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = str(
                            language,
                            "यहाँ गौशाला का बैंक खाता, आधिकारिक UPI ID, UPI QR फोटो व सार्वजनिक Razorpay Key सेट करें। Razorpay Secret केवल Firebase Secret Manager में रखें।",
                            "Configure official Bank Details, UPI ID, UPI QR Photo, and Public Razorpay Key here. Keep Razorpay Secrets strictly in Firebase Secret Manager."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = DarkText,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                // Overall Donation Payments Toggle
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (cfgPaymentsEnabled) SoftGreenTint.copy(alpha = 0.65f) else SoftRedTint,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = str(language, "दान भुगतान सुविधा चालू रखें", "Enable Donation Payments"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (cfgPaymentsEnabled) {
                                    str(language, "आम जन UPI / बैंक / गेटवे से दान कर सकते हैं", "Public donors can submit donations")
                                } else {
                                    str(language, "सभी दान भुगतान अस्थायी रूप से बंद हैं", "All donation payments are paused")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfgPaymentsEnabled,
                            enabled = !isSaving,
                            onCheckedChange = { hasLocalEdits = true; cfgPaymentsEnabled = it; cfgErr = null },
                            modifier = Modifier.testTag("payment_cfg_payments_switch")
                        )
                    }
                }

                HorizontalDivider()
                Text(
                    text = str(language, "1. UPI एवं आधिकारिक QR कोड", "1. UPI ID & Official QR Photo"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = ForestGreen
                )
                OutlinedTextField(
                    value = cfgVpa,
                    onValueChange = { hasLocalEdits = true; cfgVpa = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "गौशाला आधिकारिक UPI ID (VPA)", "Official Goshala UPI ID (VPA)")) },
                    placeholder = { Text("jaybholegoshala@sbi") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_upi_vpa")
                )
                OutlinedTextField(
                    value = cfgPayee,
                    onValueChange = { hasLocalEdits = true; cfgPayee = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "गौशाला / प्राप्तकर्ता नाम (Payee Name)", "Goshala Payee Name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_payee_name")
                )

                // Official UPI QR Code Image Upload / Replace / Remove & Live Donor Preview
                val previewCleanVpa = cfgVpa.trim()
                val previewCleanPayee = cfgPayee.trim().ifBlank { PublicPaymentConfig.DEFAULT_INITIAL_PAYEE_NAME }
                val previewGeneratedQrBitmap = remember(previewCleanVpa, previewCleanPayee) {
                    if (cfgQrUrl.isBlank() &&
                        PublicPaymentConfig.UPI_VPA_REGEX.matches(previewCleanVpa) &&
                        !previewCleanVpa.equals(PublicPaymentConfig.DEFAULT_INITIAL_UPI_VPA, ignoreCase = true)
                    ) {
                        val previewUri = DonationPaymentHelper.buildUpiPaymentUri(
                            upiVpa = previewCleanVpa,
                            payeeName = previewCleanPayee,
                            amountInr = 101.0,
                            transactionNote = "Jay Bhole Gosala Seva"
                        )
                        if (previewUri.isNotBlank()) runCatching { QrAndExportUtils.generateQrBitmap(previewUri, 300) }.getOrNull() else null
                    } else null
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SoftGreenTint.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_live_preview_card")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = str(language, "लाइव डोनर प्रीव्यू एवं आधिकारिक QR फोटो", "Live Donor Preview & Official UPI QR"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ForestGreen
                        )
                        Text(
                            text = if (previewCleanVpa.isNotBlank()) {
                                "$previewCleanPayee  •  $previewCleanVpa"
                            } else {
                                previewCleanPayee
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = DarkText
                        )
                        if (cfgQrUrl.isNotBlank()) {
                            AsyncImage(
                                model = cfgQrUrl,
                                contentDescription = "Admin Selected UPI QR Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(145.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                                    .padding(4.dp)
                                    .testTag("payment_cfg_qr_preview")
                            )
                        } else if (previewCleanVpa.equals(PublicPaymentConfig.DEFAULT_INITIAL_UPI_VPA, ignoreCase = true)) {
                            Image(
                                painter = painterResource(R.drawable.img_initial_kotak_811_qr),
                                contentDescription = "Initial Kotak 811 QR Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(145.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                                    .padding(4.dp)
                                    .testTag("payment_cfg_initial_kotak_preview")
                            )
                        } else if (previewGeneratedQrBitmap != null) {
                            Image(
                                bitmap = previewGeneratedQrBitmap.asImageBitmap(),
                                contentDescription = "Generated UPI QR Preview",
                                modifier = Modifier
                                    .size(145.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                                    .padding(4.dp)
                                    .testTag("payment_cfg_generated_qr_preview")
                            )
                        } else {
                            Text(
                                text = str(
                                    language,
                                    "कोई कस्टम QR फोटो अपलोड नहीं है। आप चाहें तो बैंक से प्राप्त आधिकारिक QR फोटो अपलोड कर सकते हैं।",
                                    "No custom QR photo uploaded. Optionally upload your official bank QR photo."
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                enabled = !isSaving,
                                onClick = {
                                    qrPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.testTag("payment_cfg_upload_qr_btn")
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    if (cfgQrUrl.isNotBlank()) str(language, "QR बदलें", "Replace QR")
                                    else str(language, "QR फोटो अपलोड करें", "Upload QR Photo")
                                )
                            }
                            if (cfgQrUrl.isNotBlank()) {
                                OutlinedButton(
                                    enabled = !isSaving,
                                    onClick = {
                                        hasLocalEdits = true
                                        cfgQrUrl = ""
                                        cfgQrStoragePath = ""
                                        cfgErr = null
                                    },
                                    modifier = Modifier.testTag("payment_cfg_remove_qr_btn")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = AlertRed, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(str(language, "QR हटाएँ", "Remove QR"), color = AlertRed)
                                }
                            }
                            if (publicPaymentConfig.upiQrImageUrl.isNotBlank() &&
                                cfgQrUrl.trim() != publicPaymentConfig.upiQrImageUrl.trim()
                            ) {
                                OutlinedButton(
                                    enabled = !isSaving,
                                    onClick = {
                                        hasLocalEdits = true
                                        cfgQrUrl = publicPaymentConfig.upiQrImageUrl
                                        cfgQrStoragePath = publicPaymentConfig.upiQrStoragePath
                                        cfgErr = null
                                    },
                                    modifier = Modifier.testTag("payment_cfg_revert_saved_qr_btn")
                                ) {
                                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(str(language, "पुराना सेव QR वापस लगाएँ", "Restore Old QR"))
                                }
                            }
                            if (!previewCleanVpa.equals(PublicPaymentConfig.DEFAULT_INITIAL_UPI_VPA, ignoreCase = true) ||
                                previewCleanPayee != PublicPaymentConfig.DEFAULT_INITIAL_PAYEE_NAME
                            ) {
                                OutlinedButton(
                                    enabled = !isSaving,
                                    onClick = {
                                        hasLocalEdits = true
                                        cfgVpa = PublicPaymentConfig.DEFAULT_INITIAL_UPI_VPA
                                        cfgPayee = PublicPaymentConfig.DEFAULT_INITIAL_PAYEE_NAME
                                        cfgQrUrl = ""
                                        cfgQrStoragePath = ""
                                        cfgErr = null
                                    },
                                    modifier = Modifier.testTag("payment_cfg_restore_kotak_btn")
                                ) {
                                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(str(language, "Kotak 811 प्रारंभिक भरें", "Restore Kotak 811"))
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Text(
                    text = str(language, "2. गौशाला बैंक खाता विवरण", "2. Goshala Bank Account Details"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = ForestGreen
                )
                OutlinedTextField(
                    value = cfgBankHolder,
                    onValueChange = { hasLocalEdits = true; cfgBankHolder = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "बैंक खाता धारक का नाम", "Bank Account Holder Name")) },
                    placeholder = { Text("Jay Bhole Gosala Samiti") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_bank_holder")
                )
                OutlinedTextField(
                    value = cfgBankName,
                    onValueChange = { hasLocalEdits = true; cfgBankName = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "बैंक का नाम", "Bank Name")) },
                    placeholder = { Text("State Bank of India") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_bank_name")
                )
                OutlinedTextField(
                    value = cfgBankAccount,
                    onValueChange = { hasLocalEdits = true; cfgBankAccount = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "बैंक खाता संख्या (Account Number)", "Bank Account Number")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_bank_account")
                )
                OutlinedTextField(
                    value = cfgBankIfsc,
                    onValueChange = { hasLocalEdits = true; cfgBankIfsc = it.uppercase(); cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "IFSC कोड", "IFSC Code")) },
                    placeholder = { Text("SBIN0001234") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_bank_ifsc")
                )
                OutlinedTextField(
                    value = cfgBankBranch,
                    onValueChange = { hasLocalEdits = true; cfgBankBranch = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "बैंक शाखा (Branch)", "Bank Branch")) },
                    placeholder = { Text("पोरसा, मुरैना") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_bank_branch")
                )

                HorizontalDivider()
                Text(
                    text = str(language, "3. Razorpay ऑनलाइन गेटवे", "3. Razorpay Online Gateway"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = ForestGreen
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(str(language, "Razorpay ऑनलाइन गेटवे सक्रिय करें", "Enable Razorpay Gateway"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = cfgRzpEnabled,
                        enabled = !isSaving,
                        onCheckedChange = { hasLocalEdits = true; cfgRzpEnabled = it; cfgErr = null },
                        modifier = Modifier.testTag("payment_cfg_rzp_switch")
                    )
                }
                OutlinedTextField(
                    value = cfgRzpKey,
                    onValueChange = { hasLocalEdits = true; cfgRzpKey = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text("Razorpay Key ID (rzp_test_... / rzp_live_...)") },
                    placeholder = { Text("rzp_test_xxxxxxxxxx") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_rzp_key")
                )
                if (cleanKey.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (!keyLooksValid) SoftRedTint else if (isTestKey) SoftGoldTint else SoftGreenTint,
                        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("payment_cfg_rzp_mode_badge")
                    ) {
                        Text(
                            text = when {
                                !keyLooksValid -> str(language, "अमान्य Key ID प्रारूप — rzp_test_... या rzp_live_... आवश्यक", "Invalid Key ID format — expected rzp_test_... or rzp_live_...")
                                isTestKey -> str(language, "Test Mode Key पहचाना गया (rzp_test_...)", "Test Mode Key detected (rzp_test_...)")
                                else -> str(language, "Live Mode Key पहचाना गया (rzp_live_...)", "Live Mode Key detected (rzp_live_...)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (!keyLooksValid) AlertRed else if (isTestKey) Saffron else GoshalaGreen,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = cfgFuncUrl,
                    onValueChange = { hasLocalEdits = true; cfgFuncUrl = it; cfgErr = null },
                    enabled = !isSaving,
                    label = { Text(str(language, "Cloud Functions URL", "Cloud Functions Base URL")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("payment_cfg_functions_url")
                )
                if (isSaving) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ForestGreen)
                        Text(
                            text = str(language, "QR व भुगतान सेटिंग्स सेव हो रही हैं...", "Saving QR & payment settings..."),
                            style = MaterialTheme.typography.labelSmall,
                            color = ForestGreen
                        )
                    }
                }
                cfgErr?.let {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SoftRedTint,
                        border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = it,
                            color = AlertRed,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(8.dp).testTag("payment_cfg_error")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    val cleanVpa = cfgVpa.trim()
                    val cleanAcc = cfgBankAccount.trim().replace(" ", "")
                    val cleanIfsc = cfgBankIfsc.trim().uppercase()
                    val cleanQr = cfgQrUrl.trim()
                    val newCfg = publicPaymentConfig.copy(
                        paymentsEnabled = cfgPaymentsEnabled,
                        upiVpa = cleanVpa,
                        upiPayeeName = cfgPayee.trim().ifBlank { GosalaBrand.NAME_EN },
                        upiQrImageUrl = cleanQr,
                        upiQrStoragePath = if (cleanQr == publicPaymentConfig.upiQrImageUrl.trim()) cfgQrStoragePath else "",
                        bankAccountHolderName = cfgBankHolder.trim(),
                        bankName = cfgBankName.trim(),
                        bankAccountNumber = cleanAcc,
                        bankIfscCode = cleanIfsc,
                        bankBranch = cfgBankBranch.trim(),
                        razorpayEnabled = cfgRzpEnabled,
                        razorpayKeyId = cleanKey,
                        functionsBaseUrl = cfgFuncUrl.trim()
                    )
                    val validationError = newCfg.validateForAdminSave(isHindi = language == AppLanguage.HINDI)
                    if (validationError != null) {
                        cfgErr = validationError
                        return@Button
                    }
                    cfgErr = null
                    if (onSavePublicPaymentConfigAsync != null) {
                        isSaving = true
                        coroutineScope.launch {
                            val result = try {
                                onSavePublicPaymentConfigAsync(newCfg)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Result.failure(e)
                            } finally {
                                isSaving = false
                            }
                            result.fold(
                                onSuccess = {
                                    hasLocalEdits = false
                                    onDismiss()
                                },
                                onFailure = { err ->
                                    cfgErr = err.message?.takeIf { it.isNotBlank() }
                                        ?: str(
                                            language,
                                            "सेटिंग्स सेव नहीं हो सकीं। कृपया इंटरनेट व लॉगिन जांचकर पुनः प्रयास करें।",
                                            "Unable to save settings. Check network and retry."
                                        )
                                }
                            )
                        }
                    } else {
                        onSavePublicPaymentConfig(newCfg)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                modifier = Modifier.testTag("save_payment_cfg_button")
            ) {
                Text(
                    if (isSaving) str(language, "सेव हो रहा है...", "Saving...")
                    else str(language, "सुरक्षित करें", "Save Settings")
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !isSaving, onClick = onDismiss) {
                Text(str(language, "रद्द करें", "Cancel"))
            }
        }
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RazorpayStandardCheckoutDialog(
    language: AppLanguage,
    orderResult: GatewayOrderResult,
    donorName: String,
    donorEmail: String,
    donorPhone: String,
    purpose: String,
    onPaymentSuccess: (orderId: String, paymentId: String, signature: String) -> Unit,
    onPaymentFailed: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val checkoutHtml = remember(orderResult.orderId, orderResult.razorpayKeyId, orderResult.amountPaise, donorName, donorEmail, donorPhone, purpose) {
        val optionsJson = JSONObject().apply {
            put("key", orderResult.razorpayKeyId)
            put("amount", orderResult.amountPaise)
            put("currency", "INR")
            put("name", GosalaBrand.NAME_EN)
            put("description", "Gau Seva Donation ($purpose)")
            put("order_id", orderResult.orderId)
            put(
                "prefill",
                JSONObject().apply {
                    if (donorName.isNotBlank()) put("name", donorName.take(80))
                    if (donorEmail.isNotBlank()) put("email", donorEmail.take(100))
                    if (donorPhone.isNotBlank()) put("contact", donorPhone.take(20))
                }
            )
            put("theme", JSONObject().apply { put("color", "#124B32") })
        }.toString()

        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <script src="https://checkout.razorpay.com/v1/checkout.js"></script>
        </head>
        <body style="font-family:sans-serif;display:flex;flex-direction:column;align-items:center;justify-content:center;min-height:90vh;margin:0;padding:16px;background:#F7FAF8;color:#124B32;text-align:center;">
          <h3 style="margin-bottom:8px;">Jay Bhole Gosala Samiti</h3>
          <p id="statusMsg" style="font-size:14px;color:#3E4F46;">सुरक्षित Razorpay पेमेंट विंडो लोड हो रही है...</p>
          <button id="retryBtn" style="display:none;margin-top:12px;padding:10px 18px;border:none;border-radius:10px;background:#124B32;color:#fff;font-weight:bold;" onclick="openRzp()">Retry Checkout</button>
          <script>
            function openRzp() {
              if (typeof Razorpay === 'undefined') {
                document.getElementById('statusMsg').innerText = 'Razorpay Checkout SDK लोड नहीं हो सका। इंटरनेट जाँचें।';
                document.getElementById('retryBtn').style.display = 'inline-block';
                if (window.AndroidRazorpayBridge) {
                  window.AndroidRazorpayBridge.onError('SDK_UNAVAILABLE', 'Razorpay Checkout SDK failed to load');
                }
                return;
              }
              var options = $optionsJson;
              options.handler = function (response) {
                if (window.AndroidRazorpayBridge) {
                  window.AndroidRazorpayBridge.onSuccess(
                    response.razorpay_order_id || options.order_id || '',
                    response.razorpay_payment_id || '',
                    response.razorpay_signature || ''
                  );
                }
              };
              options.modal = {
                ondismiss: function () {
                  if (window.AndroidRazorpayBridge) {
                    window.AndroidRazorpayBridge.onDismiss();
                  }
                }
              };
              var rzp = new Razorpay(options);
              rzp.on('payment.failed', function (resp) {
                var err = (resp && resp.error) || {};
                if (window.AndroidRazorpayBridge) {
                  window.AndroidRazorpayBridge.onError(
                    String(err.code || 'PAYMENT_FAILED'),
                    String(err.description || err.reason || 'Payment failed')
                  );
                }
              });
              rzp.open();
            }
            window.addEventListener('load', function () { setTimeout(openRzp, 200); });
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = str(language, "सुरक्षित ऑनलाइन भुगतान (Razorpay)", "Secure Online Payment (Razorpay)"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = ForestGreen
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = str(language, "बंद करें", "Close"))
                    }
                }
                HorizontalDivider()
                loadError?.let { err ->
                    Text(
                        text = err,
                        color = AlertRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp)
                    )
                }
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            addJavascriptInterface(
                                AndroidRazorpayBridge(
                                    mainHandler = mainHandler,
                                    onPaymentSuccess = onPaymentSuccess,
                                    onPaymentFailed = onPaymentFailed,
                                    onDismiss = onDismiss
                                ),
                                "AndroidRazorpayBridge"
                            )
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val url = request?.url ?: return false
                                    return handleRazorpayWebViewUri(ctx, url, language)
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    // Fail closed on TLS/SSL errors (Play Security requirement)
                                    handler?.cancel()
                                    loadError = str(
                                        language,
                                        "सुरक्षित SSL कनेक्शन सत्यापित नहीं हो सका। भुगतान विंडो सुरक्षा कारणों से रोक दी गई है।",
                                        "Secure SSL connection could not be verified. Checkout halted for security."
                                    )
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        loadError = error?.description?.toString()
                                    }
                                }
                            }
                            loadDataWithBaseURL(
                                "https://gen-lang-client-0821187064.web.app",
                                checkoutHtml,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    onRelease = { webView ->
                        runCatching {
                            webView.stopLoading()
                            webView.removeJavascriptInterface("AndroidRazorpayBridge")
                            webView.clearHistory()
                            webView.destroy()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
            }
        }
    }
}

internal val EXTERNAL_PAYMENT_SCHEMES = setOf(
    "upi",
    "tez",
    "gpay",
    "phonepe",
    "paytmmp",
    "bhim",
    "credpay",
    "amazonpay"
)

internal fun isAllowedWebViewNavigationUri(uri: Uri?): Boolean {
    val scheme = uri?.scheme?.trim()?.lowercase() ?: return false
    return scheme == "https" || scheme == "http" || scheme == "about"
}

internal fun handleRazorpayWebViewUri(
    context: Context,
    uri: Uri,
    language: AppLanguage
): Boolean {
    val scheme = uri.scheme?.trim()?.lowercase().orEmpty()
    if (isAllowedWebViewNavigationUri(uri)) {
        return false
    }
    if (scheme == "intent") {
        val parsed = runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull()
        if (parsed != null) {
            parsed.selector = null
            parsed.component = null
            if (context !is Activity) parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val dataScheme = parsed.data?.scheme?.trim()?.lowercase().orEmpty()
            val launched = if (dataScheme in EXTERNAL_PAYMENT_SCHEMES) {
                runCatching { context.startActivity(parsed) }.isSuccess
            } else {
                false
            }
            if (!launched) {
                val fallbackUrl = parsed.getStringExtra("browser_fallback_url")?.trim().orEmpty()
                if (fallbackUrl.startsWith("https://", ignoreCase = true)) {
                    val viewFallback = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
                        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(viewFallback) }
                } else {
                    Toast.makeText(
                        context,
                        str(language, "संबंधित UPI ऐप इस डिवाइस पर नहीं मिला — अन्य भुगतान विकल्प चुनें", "UPI app not installed on this device — try another payment option"),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        return true
    }
    if (scheme in EXTERNAL_PAYMENT_SCHEMES) {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(
                    context,
                    str(language, "इस डिवाइस पर UPI ऐप उपलब्ध नहीं है — कृपया UPI ID या कार्ड विकल्प चुनें", "No UPI app available on this device — please choose another payment option"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        return true
    }
    // Block arbitrary/untrusted non-HTTP custom schemes inside Checkout WebView
    return true
}

@Keep
internal class AndroidRazorpayBridge(
    private val mainHandler: Handler,
    private val onPaymentSuccess: (orderId: String, paymentId: String, signature: String) -> Unit,
    private val onPaymentFailed: (String) -> Unit,
    private val onDismiss: () -> Unit
) {
    @JavascriptInterface
    fun onSuccess(orderId: String, paymentId: String, signature: String) {
        mainHandler.post { onPaymentSuccess(orderId, paymentId, signature) }
    }

    @JavascriptInterface
    fun onError(code: String, description: String) {
        mainHandler.post {
            onPaymentFailed(listOf(code, description).filter { it.isNotBlank() }.joinToString(": "))
        }
    }

    @JavascriptInterface
    fun onDismiss() {
        mainHandler.post { onDismiss() }
    }
}

@Composable
private fun DonationKpiTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(12.dp),
        color = SoftGreenTint
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ForestGreen)
        }
    }
}

@Composable
private fun SponsorshipTabContent(
    language: AppLanguage,
    session: UserSession,
    cattleList: List<Cattle>,
    sponsorshipsState: DataUiState<List<Sponsorship>>,
    preselectedCattle: Cattle?,
    onClearPreselected: () -> Unit,
    onSubmitSponsorship: (Sponsorship) -> Unit,
    onReviewSponsorship: (Sponsorship, Boolean) -> Unit,
    onVerifySponsorshipPayment: (Sponsorship, String) -> Unit,
    onOpenCertificate: (Sponsorship) -> Unit,
    onEditSponsorship: (Sponsorship) -> Unit,
    onDeleteSponsorship: (Sponsorship) -> Unit
) {
    val isHindi = language == AppLanguage.HINDI
    val sponsorable = cattleList.filter { it.publicApproved && it.sponsorshipAvailable }
    var selectedCow by remember(preselectedCattle, sponsorable) {
        mutableStateOf(preselectedCattle ?: sponsorable.firstOrNull())
    }
    var applicantName by remember(session.displayName) { mutableStateOf(session.displayName) }
    var phone by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var durationMonths by remember { mutableStateOf("3") }
    var monthlySupport by remember(selectedCow) { mutableStateOf((selectedCow?.monthlySupportInr ?: 2100L).toString()) }
    var message by remember { mutableStateOf("") }
    var paymentMode by remember { mutableStateOf("CASH") }
    var paymentRef by remember { mutableStateOf("") }
    var disclaimerChecked by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val parsedMonths = (durationMonths.toLongOrNull() ?: 3L).coerceIn(1L, 120L)
    val parsedMonthly = (monthlySupport.toDoubleOrNull() ?: (selectedCow?.monthlySupportInr?.toDouble() ?: 2100.0)).coerceAtLeast(100.0)
    val totalAdoptionAmount = (parsedMonthly * parsedMonths).toInt()

    val canAdd = session.role == UserRole.PUBLIC || session.canAdd(AppModule.DONATIONS)
    val canEdit = session.canEdit(AppModule.DONATIONS)
    val canDelete = session.canDelete(AppModule.DONATIONS)

    LazyColumn(
        modifier = Modifier.testTag("sponsorships_lazy_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (canAdd) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = str(language, "गौ-गोद योजना (सेवा प्रायोजन) आवेदन", "Cow Adoption (Seva Sponsorship) Application"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForestGreen
                        )
                        if (sponsorable.isEmpty()) {
                            Text(
                                text = str(language, "अभी कोई स्वीकृत गाय प्रायोजन हेतु सूचीबद्ध नहीं है।", "No public cows are currently listed for sponsorship."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = str(language, "उपलब्ध गाय चुनें (फोटो, ID व विवरण):", "Select an Available Cow (Photo, ID & Details):"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                sponsorable.forEach { cow ->
                                    val isSelected = selectedCow?.id == cow.id
                                    val healthColor = if (cow.healthStatus == "HEALTHY") GoshalaGreen else Saffron
                                    val healthLabel = if (cow.healthStatus == "HEALTHY") {
                                        str(language, "स्वस्थ", "Healthy")
                                    } else {
                                        str(language, "निगरानी में", "Under Care")
                                    }
                                    Card(
                                        onClick = {
                                            selectedCow = cow
                                            monthlySupport = cow.monthlySupportInr.toString()
                                            onClearPreselected()
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) ForestGreen else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSelected) SoftGreenTint else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                        ),
                                        modifier = Modifier
                                            .width(210.dp)
                                            .testTag("sponsor_cow_card_${cow.animalCode}")
                                    ) {
                                        Column {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(104.dp)
                                            ) {
                                                CowPhotoImage(
                                                    photoUri = cow.photoUri,
                                                    contentDescription = cow.name,
                                                    contentScale = ContentScale.Crop,
                                                    testTagPrefix = "sponsor_cow_photo_${cow.animalCode}",
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = healthColor,
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(6.dp)
                                                ) {
                                                    Text(
                                                        text = healthLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                if (isSelected) {
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = ForestGreen,
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(6.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Default.Check,
                                                            contentDescription = str(language, "चयनित", "Selected"),
                                                            tint = Color.White,
                                                            modifier = Modifier
                                                                .padding(4.dp)
                                                                .size(14.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = cow.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = ForestGreen,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "ID: ${cow.animalCode}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = DarkText
                                                )
                                                Text(
                                                    text = listOf(cow.breed, cow.ageText).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { str(language, "देशी गौवंश", "Indigenous Cow") },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (!cow.notes.isNullOrBlank()) {
                                                    Text(
                                                        text = cow.notes,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(
                                                    text = "₹${cow.monthlySupportInr} / ${str(language, "माह", "month")}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Saffron
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            selectedCow?.let { cow ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = SoftGoldTint,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sponsor_total_amount_box")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${str(language, "चयनित गाय", "Selected Cow")}: ${cow.name} (${cow.animalCode})",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = DarkText
                                            )
                                            Text(
                                                text = "₹${parsedMonthly.toInt()}/${str(language, "माह", "mo")} × $parsedMonths ${str(language, "माह", "mo")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = DarkText.copy(alpha = 0.8f)
                                            )
                                        }
                                        Text(
                                            text = "₹$totalAdoptionAmount",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = ForestGreen
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = applicantName,
                                onValueChange = { applicantName = it; errorMsg = null },
                                label = { Text(str(language, "आवेदक का नाम *", "Applicant Name *")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("sponsor_name_input")
                            )
                            OutlinedTextField(
                                value = phone,
                                onValueChange = { phone = it; errorMsg = null },
                                label = { Text(str(language, "मोबाइल नंबर *", "Phone *")) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("sponsor_phone_input")
                            )
                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it; errorMsg = null },
                                label = { Text(str(language, "पता *", "Address *")) },
                                modifier = Modifier.fillMaxWidth().testTag("sponsor_address_input")
                            )
                            Text(
                                text = str(language, "गोद लेने की अवधि चुनें:", "Select Adoption Duration:"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("1", "3", "6", "12").forEach { m ->
                                    FilterChip(
                                        selected = durationMonths == m,
                                        onClick = { durationMonths = m },
                                        label = { Text("$m ${str(language, "माह", "Mo")}", maxLines = 1) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("sponsor_duration_$m")
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = monthlySupport,
                                onValueChange = { monthlySupport = it },
                                label = { Text(str(language, "मासिक सेवा राशि (₹)", "Monthly Support (₹)")) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("sponsor_monthly_input")
                            )
                            OutlinedTextField(
                                value = message,
                                onValueChange = { message = it },
                                label = { Text(str(language, "संदेश / संकल्प (वैकल्पिक)", "Message / Dedication (Optional)")) },
                                modifier = Modifier.fillMaxWidth().testTag("sponsor_message_input")
                            )

                            Text(
                                text = str(language, "भुगतान माध्यम चुनें:", "Select Payment Mode:"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ProductOrder.ALL_PAYMENT_MODES.forEach { mode ->
                                    FilterChip(
                                        selected = paymentMode == mode,
                                        onClick = { paymentMode = mode },
                                        label = { Text(paymentModeLabel(mode, isHindi), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("sponsor_pay_mode_${mode.lowercase()}")
                                    )
                                }
                            }
                            if (paymentMode != "CASH") {
                                OutlinedTextField(
                                    value = paymentRef,
                                    onValueChange = { paymentRef = it },
                                    label = { Text(str(language, "UPI / ऑनलाइन ट्रांज़ैक्शन संदर्भ (यदि भुगतान किया हो)", "UPI / Online Ref (if paid)")) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("sponsor_payment_ref_input")
                                )
                            }
                            Text(
                                text = str(
                                    language,
                                    "भुगतान सत्यापन: नकद या ऑनलाइन भुगतान संदर्भ की पुष्टि प्रशासक द्वारा की जाएगी (Pending → Paid → Verified)।",
                                    "Payment Verification: Cash/Online payments are verified by Admin (Pending → Paid → Verified)."
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = disclaimerChecked,
                                    onCheckedChange = { disclaimerChecked = it },
                                    modifier = Modifier.testTag("sponsor_disclaimer_checkbox")
                                )
                                Text(
                                    text = str(
                                        language,
                                        "मैं समझता/समझती हूँ कि गौ-गोद (प्रायोजन) केवल चारा व सेवा सहयोग है, इससे गाय का कानूनी स्वामित्व हस्तांतरित नहीं होता।",
                                        "I understand cow sponsorship supports daily care only and does NOT transfer legal ownership of the cow."
                                    ),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            errorMsg?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.labelSmall) }
                            Button(
                                onClick = {
                                    val cow = selectedCow
                                    if (cow == null || applicantName.isBlank() || phone.filter { it.isDigit() }.length < 6 || address.isBlank() || !disclaimerChecked) {
                                        errorMsg = str(language, "कृपया सभी विवरण भरें और कानूनी अस्वीकरण स्वीकार करें।", "Fill all fields and accept the ownership disclaimer.")
                                        return@Button
                                    }
                                    errorMsg = null
                                    val initialPayStatus = if (paymentMode != "CASH" && paymentRef.trim().isNotBlank()) "PAID" else "PENDING"
                                    val monthlyVal = monthlySupport.toDoubleOrNull()?.coerceAtLeast(100.0) ?: 2100.0
                                    val monthsVal = durationMonths.toLongOrNull()?.coerceIn(1L, 120L) ?: 3L
                                    onSubmitSponsorship(
                                        Sponsorship(
                                            applicantName = applicantName.trim(),
                                            applicantPhone = phone.trim(),
                                            applicantAddress = address.trim(),
                                            cattleId = cow.id,
                                            cattleName = cow.name,
                                            animalCode = cow.animalCode,
                                            monthlySupportInr = monthlyVal,
                                            durationMonths = monthsVal,
                                            totalSupportInr = monthlyVal * monthsVal,
                                            message = message.trim(),
                                            paymentMode = paymentMode,
                                            paymentStatus = initialPayStatus,
                                            paymentRef = paymentRef.trim(),
                                            disclaimerAccepted = true
                                        )
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().testTag("submit_sponsorship_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                            ) {
                                Text(str(language, "आवेदन जमा करें (₹$totalAdoptionAmount)", "Submit Application (₹$totalAdoptionAmount)"))
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sponsorships_view_only_banner"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SoftGoldTint)
                ) {
                    Text(
                        text = str(
                            language,
                            "आपके खाते को गौ-गोद (गोसेवा) आवेदन केवल देखने (View Only) की अनुमति है।",
                            "Your account has View-Only permission for Cow Sponsorships."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = DarkText,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        item {
            Text(str(language, "गौ-गोद आवेदन स्थिति", "Sponsorship Applications"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        when (sponsorshipsState) {
            is DataUiState.Loading -> item { CircularProgressIndicator(color = ForestGreen) }
            is DataUiState.Error -> item { EmptyStateCard(Icons.Default.ErrorOutline, "Error", sponsorshipsState.message) }
            is DataUiState.Success -> {
                if (sponsorshipsState.data.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Default.Favorite,
                            title = str(language, "कोई गौ-गोद आवेदन नहीं", "No sponsorship applications"),
                            subtitle = str(language, "आवेदन स्वीकृत होने पर यहाँ सेवा प्रमाणपत्र दिखेगा।", "Approved sponsorships generate a service certificate here.")
                        )
                    }
                } else {
                    items(sponsorshipsState.data, key = { it.id }) { sp ->
                        val payColor = when (sp.paymentStatus) {
                            "VERIFIED" -> GoshalaGreen
                            "PAID" -> Color(0xFF1565C0)
                            else -> Saffron
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sponsorship_card_${sp.id}"),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${sp.cattleName} (${sp.animalCode})", fontWeight = FontWeight.Bold)
                                    Text(
                                        text = sp.status,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (sp.status) {
                                            "APPROVED" -> GoshalaGreen
                                            "REJECTED" -> AlertRed
                                            else -> Saffron
                                        },
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = "${sp.applicantName} • ₹${sp.monthlySupportInr.toInt()}/माह × ${sp.durationMonths} माह = ₹${sp.totalSupportInr.toInt()}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = payColor.copy(alpha = 0.12f)
                                    ) {
                                        Text(
                                            text = "${paymentModeLabel(sp.paymentMode, isHindi)} • ${paymentStatusLabel(sp.paymentStatus, isHindi)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = payColor,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    if (sp.paymentRef.isNotBlank()) {
                                        Text(
                                            text = "Ref: ${sp.paymentRef}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (sp.message.isNotBlank()) {
                                    Text(
                                        text = "${str(language, "संदेश", "Message")}: ${sp.message}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (sp.status == "APPROVED") {
                                        OutlinedButton(onClick = { onOpenCertificate(sp) }) {
                                            Text(str(language, "प्रमाणपत्र", "Certificate"))
                                        }
                                    }
                                    if (canEdit && sp.status == "PENDING") {
                                        Button(
                                            onClick = { onReviewSponsorship(sp, true) },
                                            colors = ButtonDefaults.buttonColors(containerColor = GoshalaGreen),
                                            modifier = Modifier.testTag("sponsorship_approve_${sp.id}")
                                        ) { Text(str(language, "स्वीकृत", "Approve")) }
                                        TextButton(
                                            onClick = { onReviewSponsorship(sp, false) },
                                            colors = ButtonDefaults.textButtonColors(contentColor = AlertRed),
                                            modifier = Modifier.testTag("sponsorship_reject_${sp.id}")
                                        ) { Text(str(language, "अस्वीकार", "Reject")) }
                                    }
                                    if (canEdit && sp.paymentStatus != "VERIFIED") {
                                        FilledTonalButton(
                                            onClick = { onVerifySponsorshipPayment(sp, "VERIFIED") },
                                            modifier = Modifier.testTag("sponsorship_verify_payment_${sp.id}")
                                        ) {
                                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(str(language, "भुगतान सत्यापित", "Verify Pay"))
                                        }
                                    }
                                    if (canEdit) {
                                        IconButton(
                                            onClick = { onEditSponsorship(sp) },
                                            modifier = Modifier.testTag("sponsorship_edit_${sp.id}")
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = str(language, "संपादित करें", "Edit"), tint = ForestGreen)
                                        }
                                    }
                                    if (canDelete) {
                                        IconButton(
                                            onClick = { onDeleteSponsorship(sp) },
                                            modifier = Modifier.testTag("sponsorship_delete_${sp.id}")
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = str(language, "हटाएं", "Delete"), tint = AlertRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
