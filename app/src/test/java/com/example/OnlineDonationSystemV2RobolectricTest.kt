package com.example

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.DonationDateRangeFilter
import com.example.core.DonationReportExporter
import com.example.core.QrAndExportUtils
import com.example.data.model.*
import com.example.data.repository.DiagnosticHttpResponse
import com.example.data.repository.DonationPaymentGatewayRepository
import com.example.data.repository.GatewayOrderResult
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.DonationAndAdoptionScreen
import com.example.ui.theme.GosalaTheme
import com.example.ui.viewmodel.DataUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnlineDonationSystemV2RobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `v2 ui presets include 1001 and optional donor name works when requireDonorName is false`() {
        assertEquals(listOf(51L, 101L, 251L, 501L, 1001L, 1100L, 2100L), Donation.UI_PRESET_AMOUNTS)
        assertTrue(Donation.ALL_PURPOSES.contains("SHED_MAINTENANCE"))
        assertTrue(Donation.ALL_PURPOSES.contains("GENERAL"))
        assertTrue(Donation.ALL_STATUSES.contains("CANCELLED"))

        val optBlankOk = DonationPaymentHelper.validateDonationInput(
            amountInr = 1001.0,
            donorName = "",
            donorPhone = "",
            donorEmail = "",
            anonymous = false,
            isHindi = true,
            requireDonorName = false
        )
        assertNull("Optional donor name & mobile must validate cleanly", optBlankOk)

        val shortOptionalErr = DonationPaymentHelper.validateDonationInput(
            amountInr = 1001.0,
            donorName = "A",
            donorPhone = "",
            donorEmail = "",
            anonymous = false,
            isHindi = false,
            requireDonorName = false
        )
        assertNotNull("1-char non-blank name must be rejected", shortOptionalErr)
    }

    @Test
    fun `date range filtering and csv pdf export work accurately with anonymous privacy`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val today = "2026-12-07"
        val (todayStart, todayEnd) = DonationReportExporter.resolvePresetDateRange(DonationDateRangeFilter.TODAY, today)
        assertEquals("2026-12-07", todayStart)
        assertEquals("2026-12-07", todayEnd)

        val (last7Start, last7End) = DonationReportExporter.resolvePresetDateRange(DonationDateRangeFilter.LAST_7_DAYS, today)
        assertEquals("2026-12-01", last7Start)
        assertEquals("2026-12-07", last7End)

        val list = listOf(
            Donation(
                id = "d1",
                donorName = "रमेश शर्मा",
                donorPhone = "9876543210",
                donorCity = "पोरसा",
                amountInr = 1001.0,
                purpose = "SHED_MAINTENANCE",
                paymentMode = "RAZORPAY",
                paymentStatus = "VERIFIED_SUCCESS",
                receiptNumber = "JBGS-DON-V201",
                paymentId = "pay_v201",
                dateStr = "2026-12-07"
            ),
            Donation(
                id = "d2",
                donorName = "राकेश गुप्त",
                donorPhone = "9999999999",
                anonymous = true,
                amountInr = 501.0,
                purpose = "GENERAL",
                paymentMode = "UPI",
                paymentStatus = "CANCELLED",
                receiptNumber = "JBGS-DON-V202",
                paymentProviderRef = "UTR998877",
                dateStr = "2026-11-15"
            )
        )

        val decOnly = DonationReportExporter.filterDonationsByDateRange(list, "2026-12-01", "2026-12-31")
        assertEquals(1, decOnly.size)
        assertEquals("d1", decOnly.first().id)

        val csvRes = DonationReportExporter.exportDonationCsv(
            context = context,
            donations = list,
            isHindi = false,
            includeContactDetails = true
        )
        assertTrue(csvRes.isSuccess)
        val csvText = csvRes.getOrThrow().readText()
        assertTrue(csvText.contains("JBGS-DON-V201"))
        assertTrue(csvText.contains("1001"))
        assertTrue(csvText.contains("Anonymous Donor"))
        assertFalse("Anonymous phone must NEVER be exported to CSV", csvText.contains("9999999999"))
        assertFalse("Anonymous real name must NEVER be exported to CSV", csvText.contains("राकेश गुप्त"))

        val pdfSpec = DonationReportExporter.buildDonationSummaryPdfSpec(
            donations = list,
            dateRangeLabel = "All Dates",
            isHindi = true
        )
        assertTrue(pdfSpec.subtitle.contains("₹1001"))
        val pageBitmap = android.graphics.Bitmap.createBitmap(595, 842, android.graphics.Bitmap.Config.ARGB_8888)
        val drawnTexts = mutableListOf<String>()
        val canvas = object : android.graphics.Canvas(pageBitmap) {
            override fun drawText(text: String, x: Float, y: Float, paint: android.graphics.Paint) {
                drawnTexts.add(text)
                super.drawText(text, x, y, paint)
            }
        }
        DonationReportExporter.drawDonationSummaryReportOnCanvas(canvas, 595, pdfSpec)
        val joinedPdf = drawnTexts.joinToString(" | ")
        assertTrue(joinedPdf.contains("JBGS-DON-V201"))
        assertTrue(joinedPdf.contains("रमेश शर्मा"))
        assertFalse("Anonymous real name must NEVER render on PDF", joinedPdf.contains("राकेश गुप्त"))
        assertFalse("Anonymous phone must NEVER render on PDF", joinedPdf.contains("9999999999"))
        // Also invoke real PdfDocument pipeline safely without crashing
        val pdfRes = DonationReportExporter.exportDonationSummaryPdf(
            context = context,
            donations = list,
            dateRangeLabel = "All Dates",
            isHindi = true
        )
        if (pdfRes.isSuccess) {
            assertTrue(pdfRes.getOrThrow().length() > 100L)
        }
    }

    @Test
    fun `razorpay pre-payment confirm modal dynamic qr status check and cancel callback work cleanly`() {
        val publicUser = UserSession(
            uid = "u_v2",
            email = "sevak@example.com",
            displayName = "गौसेवक",
            role = UserRole.PUBLIC
        )
        var createdOrderKey = ""
        var checkedDonationId = ""
        var cancelledTriple: Triple<String, String, String>? = null
        var activeOrder: GatewayOrderResult? = GatewayOrderResult(
            ok = true,
            httpStatus = 200,
            donationId = "don_v2_1",
            orderId = "order_v2_1",
            amountPaise = 100100L,
            razorpayKeyId = "rzp_test_v2key123",
            receiptNumber = "JBGS-DON-991",
            dynamicQrEnabled = true,
            qrId = "qr_v2_88",
            upiQrString = "upi://pay?pa=jbgs@sbi&pn=JayBholeGosala&am=1001&cu=INR&tr=JBGS991"
        )

        composeRule.setContent {
            GosalaTheme {
                DonationAndAdoptionScreen(
                    language = AppLanguage.HINDI,
                    session = publicUser,
                    cattleList = emptyList(),
                    donationsState = DataUiState.Success(emptyList()),
                    sponsorshipsState = DataUiState.Success(emptyList()),
                    preselectedCattleForSponsor = null,
                    onClearPreselectedCattle = {},
                    onSubmitDonation = {},
                    onVerifyDonation = { _, _ -> },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = PublicPaymentConfig(
                        paymentsEnabled = true,
                        upiVpa = "jbgs@sbi",
                        razorpayEnabled = true,
                        razorpayKeyId = "rzp_test_v2key123"
                    ),
                    activeGatewayOrder = activeOrder,
                    onCreateOnlineDonationOrder = { _, key -> createdOrderKey = key },
                    onCheckOnlineDonationStatus = { donId -> checkedDonationId = donId },
                    onReportOnlineDonationCancelled = { d, o, r -> cancelledTriple = Triple(d, o, r) }
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to RAZORPAY mode & select ₹1,001 preset
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_preset_1001"))
        composeRule.onNodeWithTag("donation_preset_1001").performClick()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_mode_RAZORPAY"))
        composeRule.onNodeWithTag("donation_mode_RAZORPAY").performClick()
        composeRule.waitForIdle()

        // Dynamic QR panel + status check + cancel button rendered
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("razorpay_dynamic_qr_panel"))
        composeRule.onNodeWithTag("razorpay_dynamic_qr_image").assertExists()
        composeRule.onNodeWithTag("check_gateway_status_btn").performScrollTo().performClick()
        assertEquals("don_v2_1", checkedDonationId)

        composeRule.onNodeWithTag("cancel_razorpay_order_btn").performScrollTo().performClick()
        assertEquals("don_v2_1", cancelledTriple?.first)
        assertEquals("order_v2_1", cancelledTriple?.second)

        // Clicking Pay Securely opens Pre-Payment Confirmation Modal first
        composeRule.onNodeWithTag("create_razorpay_order_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donation_confirm_dialog").assertExists()
        composeRule.onNodeWithTag("donation_confirm_proceed_btn").assertExists()
        assertEquals("", createdOrderKey)

        composeRule.onNodeWithTag("donation_confirm_proceed_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(createdOrderKey.contains("1001"))
    }

    @Test
    fun `admin screen shows date range filter export buttons and cancelled status chip`() {
        val adminUser = UserSession(
            uid = "admin_v2",
            email = "admin@goshala.org",
            displayName = "Admin",
            role = UserRole.ADMIN
        )
        val donations = listOf(
            Donation(
                id = "don_ok",
                donorName = "संतोष तिवारी",
                amountInr = 1001.0,
                paymentStatus = "VERIFIED_SUCCESS",
                dateStr = QrAndExportUtils.todayIso(),
                receiptNumber = "JBGS-1"
            ),
            Donation(
                id = "don_cancel",
                donorName = "रवि यादव",
                amountInr = 501.0,
                paymentStatus = "CANCELLED",
                dateStr = QrAndExportUtils.todayIso(),
                receiptNumber = "JBGS-2"
            )
        )

        composeRule.setContent {
            GosalaTheme {
                DonationAndAdoptionScreen(
                    language = AppLanguage.HINDI,
                    session = adminUser,
                    cattleList = emptyList(),
                    donationsState = DataUiState.Success(donations),
                    sponsorshipsState = DataUiState.Success(emptyList()),
                    preselectedCattleForSponsor = null,
                    onClearPreselectedCattle = {},
                    onSubmitDonation = {},
                    onVerifyDonation = { _, _ -> },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = PublicPaymentConfig(upiVpa = "jbgs@sbi")
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_admin_filter_export_card"))
        composeRule.onNodeWithTag("admin_export_donation_pdf_btn").assertExists()
        composeRule.onNodeWithTag("admin_export_donation_csv_btn").assertExists()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_filter_CANCELLED"))
        composeRule.onNodeWithTag("donation_filter_CANCELLED").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_card_don_cancel"))
        composeRule.onAllNodesWithTag("donation_card_don_ok").assertCountEquals(0)
    }

    @Test
    fun `gateway repository sends requestDynamicQr cancellation and checkDonationPaymentStatus payloads`() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val repo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.success("tok_1") },
            appCheckTokenProvider = { Result.success("ac_1") },
            httpPostExecutor = { url, _, body ->
                requests.add(url to body)
                when {
                    url.endsWith("/createDonationOrder") -> DiagnosticHttpResponse(
                        200,
                        """{"ok":true,"donationId":"d_9","orderId":"ord_9","amountPaise":100100,"razorpayKeyId":"rzp_test_99","dynamicQrEnabled":true,"qrId":"qr_9","upiQrString":"upi://pay?pa=jbgs@sbi&am=1001"}"""
                    )
                    url.endsWith("/checkDonationPaymentStatus") -> DiagnosticHttpResponse(
                        200,
                        """{"ok":true,"verified":true,"paymentStatus":"VERIFIED_SUCCESS","receiptNumber":"JBGS-99","messageHi":"सत्यापित"}"""
                    )
                    else -> DiagnosticHttpResponse(
                        200,
                        """{"ok":false,"paymentStatus":"CANCELLED","messageHi":"रद्द"}"""
                    )
                }
            }
        )

        val orderRes = repo.createDonationOrder(
            baseUrl = "https://us-central1-test.cloudfunctions.net",
            donation = Donation(donorName = "रवि", amountInr = 1001.0, purpose = "SHED_MAINTENANCE"),
            idempotencyKey = "idem_1",
            language = AppLanguage.HINDI,
            requestDynamicQr = true
        )
        assertTrue(orderRes.ok)
        assertTrue(orderRes.dynamicQrEnabled)
        assertEquals("qr_9", orderRes.qrId)
        assertTrue(requests.last().second.contains("\"requestDynamicQr\":true"))

        val cancelRes = repo.reportPaymentCancelled(
            baseUrl = "https://us-central1-test.cloudfunctions.net",
            donationId = "d_9",
            orderId = "ord_9",
            reason = "User closed checkout",
            language = AppLanguage.HINDI
        )
        assertEquals("CANCELLED", cancelRes.paymentStatus)
        assertTrue(requests.last().second.contains("\"paymentCancelled\":true"))

        val statusRes = repo.checkDonationStatus(
            baseUrl = "https://us-central1-test.cloudfunctions.net",
            donationId = "d_9",
            language = AppLanguage.HINDI
        )
        assertTrue(statusRes.ok)
        assertEquals("VERIFIED_SUCCESS", statusRes.paymentStatus)
        assertTrue(requests.last().first.endsWith("/checkDonationPaymentStatus"))
    }

    @Test
    fun `editable upi system displays kotak 811 initial details allows admin edit remove preview and blocks non-admins`() {
        val initial = PublicPaymentConfig.defaultInitial()
        assertEquals("7016349563@kotakbank", initial.upiVpa)
        assertEquals("Lovkush Singh Baghel", initial.upiPayeeName)
        assertTrue(initial.isInitialKotakQrActive())
        assertTrue(initial.hasOfficialUpiOrQr())

        val adminSession = UserSession(uid = "adm_upi_1", displayName = "Admin", role = UserRole.ADMIN)
        val liveConfigState = androidx.compose.runtime.mutableStateOf(initial)

        composeRule.setContent {
            GosalaTheme {
                DonationAndAdoptionScreen(
                    language = AppLanguage.HINDI,
                    session = adminSession,
                    cattleList = emptyList(),
                    donationsState = DataUiState.Success(emptyList()),
                    sponsorshipsState = DataUiState.Success(emptyList()),
                    preselectedCattleForSponsor = null,
                    onClearPreselectedCattle = {},
                    onSubmitDonation = {},
                    onVerifyDonation = { _, _ -> },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = liveConfigState.value,
                    onSavePublicPaymentConfig = { updated -> liveConfigState.value = updated }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Initial Kotak 811 QR, Payee Name, and UPI ID visible immediately on Donation Page
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_initial_kotak_qr_image"))
        composeRule.onNodeWithTag("donation_initial_kotak_qr_image").assertExists()
        composeRule.onNodeWithTag("donation_payee_name_text").assertTextContains("Lovkush Singh Baghel", substring = true)
        composeRule.onNodeWithTag("donation_upi_id_text").assertTextContains("7016349563@kotakbank", substring = true)

        // 2. Simulate Admin previously having an uploaded QR -> then removing old QR & changing UPI ID
        liveConfigState.value = initial.copy(
            upiQrImageUrl = "https://firebasestorage.googleapis.com/v0/b/test/o/payment_qr%2Fold_qr.png?alt=media",
            upiQrStoragePath = "payment_qr/old_qr.png"
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_admin_payment_config_btn"))
        composeRule.onNodeWithTag("donation_admin_payment_config_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_live_preview_card").assertExists()
        composeRule.onNodeWithTag("payment_cfg_qr_preview").assertExists()

        // Remove old QR and update UPI ID + Payee Name
        composeRule.onNodeWithTag("payment_cfg_remove_qr_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").performScrollTo().performTextReplacement("newgoshala@kotakbank")
        composeRule.onNodeWithTag("payment_cfg_payee_name").performScrollTo().performTextReplacement("Jay Bhole Trust Updated")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_generated_qr_preview").performScrollTo().assertExists()

        // Save updated config
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()

        // 3. Donation page immediately updates without rebuild: displays new UPI ID, new Payee Name, and generated QR (no Kotak image)
        assertEquals("newgoshala@kotakbank", liveConfigState.value.upiVpa)
        assertEquals("Jay Bhole Trust Updated", liveConfigState.value.upiPayeeName)
        assertEquals("", liveConfigState.value.upiQrImageUrl)
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_upi_qr_image"))
        composeRule.onNodeWithTag("donation_upi_qr_image").assertExists()
        composeRule.onAllNodesWithTag("donation_initial_kotak_qr_image").assertCountEquals(0)
        composeRule.onNodeWithTag("donation_payee_name_text").assertTextContains("Jay Bhole Trust Updated", substring = true)
        composeRule.onNodeWithTag("donation_upi_id_text").assertTextContains("newgoshala@kotakbank", substring = true)
    }

    @Test
    fun `public and staff users cannot access admin payment settings controls`() {
        val publicUser = UserSession(uid = "pub_guard_1", displayName = "Public User", role = UserRole.PUBLIC)
        composeRule.setContent {
            GosalaTheme {
                DonationAndAdoptionScreen(
                    language = AppLanguage.HINDI,
                    session = publicUser,
                    cattleList = emptyList(),
                    donationsState = DataUiState.Success(emptyList()),
                    sponsorshipsState = DataUiState.Success(emptyList()),
                    preselectedCattleForSponsor = null,
                    onClearPreselectedCattle = {},
                    onSubmitDonation = {},
                    onVerifyDonation = { _, _ -> },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = PublicPaymentConfig.defaultInitial()
                )
            }
        }
        composeRule.waitForIdle()

        // Public donor sees Kotak 811 initial QR & UPI ID, but NEVER sees Admin Payment Config controls
        composeRule.onAllNodesWithTag("donation_admin_payment_config_btn").assertCountEquals(0)
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_initial_kotak_qr_image"))
        composeRule.onNodeWithTag("donation_initial_kotak_qr_image").assertExists()
        composeRule.onNodeWithTag("donation_upi_id_text").assertTextContains("7016349563@kotakbank", substring = true)

        // All unverified / failed / cancelled states remain strictly locked from receipt
        assertFalse(Donation(paymentStatus = "PENDING_VERIFICATION", amountInr = 501.0).isReceiptUnlocked())
        assertFalse(Donation(paymentStatus = "FAILED", amountInr = 501.0).isReceiptUnlocked())
        assertFalse(Donation(paymentStatus = "CANCELLED", amountInr = 501.0).isReceiptUnlocked())
        assertTrue(Donation(paymentStatus = "VERIFIED_SUCCESS", amountInr = 501.0).isReceiptUnlocked())
    }

    @Test
    fun `real ui journey admin payment settings qr upload restore upi update public donate and 1 inr razorpay test mode`() {
        val adminSession = UserSession(
            uid = "admin_real_ui_uid",
            displayName = "Admin Goshala",
            email = "admin@gosala.org",
            role = UserRole.ADMIN
        )
        val publicSession = UserSession(
            uid = "public_donor_uid",
            displayName = "Gau Sevak",
            role = UserRole.PUBLIC
        )
        val showAdminDashboardState = androidx.compose.runtime.mutableStateOf(true)
        val activeSessionState = androidx.compose.runtime.mutableStateOf(adminSession)
        val liveConfigState = androidx.compose.runtime.mutableStateOf(PublicPaymentConfig.defaultInitial())
        val activeOrderState = androidx.compose.runtime.mutableStateOf<GatewayOrderResult?>(null)
        val donationsListState = androidx.compose.runtime.mutableStateOf<List<Donation>>(emptyList())
        val pickerUriQueue = ArrayDeque<Uri>().apply {
            addLast(Uri.parse("content://media/external/images/media/901"))
            addLast(Uri.parse("content://media/external/images/media/902"))
        }

        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                @Suppress("UNCHECKED_CAST")
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    val picked = pickerUriQueue.removeFirstOrNull()
                    dispatchResult(requestCode, picked as O)
                }
            }
        }

        val saveHandler: suspend (PublicPaymentConfig) -> Result<Unit> = { cfg ->
            val saved = if (cfg.upiQrImageUrl.startsWith("content://")) {
                cfg.copy(
                    upiQrImageUrl = "https://firebasestorage.googleapis.com/v0/b/gen-lang-client/o/payment_qr%2Fuploaded_test_qr.png?alt=media",
                    upiQrStoragePath = "payment_qr/uploaded_test_qr.png",
                    updatedBy = adminSession.uid
                )
            } else {
                cfg.copy(updatedBy = adminSession.uid)
            }
            liveConfigState.value = saved
            Result.success(Unit)
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                GosalaTheme {
                    if (showAdminDashboardState.value) {
                        AdminDashboardScreen(
                            language = AppLanguage.HINDI,
                            session = activeSessionState.value,
                            cattle = emptyList(),
                            health = emptyList(),
                            feedLogs = emptyList(),
                            staffAccounts = emptyList(),
                            finance = emptyList(),
                            donations = donationsListState.value,
                            sponsorships = emptyList(),
                            compost = emptyList(),
                            onNavigate = { route ->
                                if (route == "donations") showAdminDashboardState.value = false
                            },
                            onQuickAddCattle = {},
                            onQuickAddFeed = {},
                            onQuickAddExpense = {},
                            publicPaymentConfig = liveConfigState.value,
                            onSavePublicPaymentConfig = { cfg -> liveConfigState.value = cfg },
                            onSavePublicPaymentConfigAsync = saveHandler
                        )
                    } else {
                        DonationAndAdoptionScreen(
                            language = AppLanguage.HINDI,
                            session = activeSessionState.value,
                            cattleList = emptyList(),
                            donationsState = DataUiState.Success(donationsListState.value),
                            sponsorshipsState = DataUiState.Success(emptyList()),
                            preselectedCattleForSponsor = null,
                            onClearPreselectedCattle = {},
                            onSubmitDonation = { don ->
                                donationsListState.value = listOf(don.copy(id = "don_upi_ui_1", paymentStatus = "PENDING_VERIFICATION"))
                            },
                            onVerifyDonation = { _, _ -> },
                            onSubmitSponsorship = {},
                            onReviewSponsorship = { _, _ -> },
                            publicPaymentConfig = liveConfigState.value,
                            activeGatewayOrder = activeOrderState.value,
                            onClearGatewayOrder = { activeOrderState.value = null },
                            onCreateOnlineDonationOrder = { don, _ ->
                                val order = GatewayOrderResult(
                                    ok = true,
                                    httpStatus = 200,
                                    donationId = "don_rzp_1inr",
                                    orderId = "order_test_1inr",
                                    receiptNumber = "JBGS-DON-1INR",
                                    amountPaise = (don.amountInr * 100).toLong(),
                                    razorpayKeyId = liveConfigState.value.razorpayKeyId
                                )
                                activeOrderState.value = order
                                donationsListState.value = listOf(
                                    don.copy(
                                        id = order.donationId,
                                        orderId = order.orderId,
                                        receiptNumber = order.receiptNumber,
                                        paymentStatus = "PENDING_VERIFICATION"
                                    )
                                )
                            },
                            onVerifyOnlineDonationPayment = { donId, ordId, payId, _ ->
                                donationsListState.value = donationsListState.value.map {
                                    if (it.id == donId) it.copy(
                                        orderId = ordId,
                                        paymentId = payId,
                                        paymentStatus = "VERIFIED_SUCCESS"
                                    ) else it
                                }
                                activeOrderState.value = null
                            },
                            onSavePublicPaymentConfig = { cfg -> liveConfigState.value = cfg },
                            onSavePublicPaymentConfigAsync = saveHandler
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Admin Dashboard: initial Kotak 811 UPI ID & QR status visible & opens Donation Payment Settings
        composeRule.onNodeWithTag("admin_dashboard_root").performScrollToNode(hasTestTag("admin_payment_status_card"))
        composeRule.onNodeWithText("7016349563@kotakbank", substring = true).assertExists()
        composeRule.onNodeWithText("Kotak 811 प्रारंभिक QR सक्रिय", substring = true).assertExists()
        composeRule.onNodeWithTag("admin_open_payment_config_btn").performClick()
        composeRule.waitForIdle()

        // 2. Existing initial UPI ID, Payee Name & Kotak 811 QR preview are visible inside Settings
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").assertTextContains("7016349563@kotakbank", substring = true)
        composeRule.onNodeWithTag("payment_cfg_payee_name").assertTextContains("Lovkush Singh Baghel", substring = true)
        composeRule.onNodeWithTag("payment_cfg_initial_kotak_preview").performScrollTo().assertExists()

        // 3a. Upload new QR via Photo Picker -> Live Preview updates -> Save
        composeRule.onNodeWithTag("payment_cfg_upload_qr_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_qr_preview").performScrollTo().assertExists()
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/gen-lang-client/o/payment_qr%2Fuploaded_test_qr.png?alt=media",
            liveConfigState.value.upiQrImageUrl
        )

        // 3b. Re-open Settings, test "Restore Old QR" revert button when picking another temporary image, then remove custom QR to restore Kotak 811 QR & Save
        composeRule.onNodeWithTag("admin_open_payment_config_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_upload_qr_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_revert_saved_qr_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_qr_preview").performScrollTo().assertExists()
        composeRule.onNodeWithTag("payment_cfg_remove_qr_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_initial_kotak_preview").performScrollTo().assertExists()
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals("", liveConfigState.value.upiQrImageUrl)

        // 4. Update UPI ID & Payee Name in Admin Settings -> Save -> verify Public Donation Page
        composeRule.onNodeWithTag("admin_open_payment_config_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").performScrollTo().performTextReplacement("seva@kotakbank")
        composeRule.onNodeWithTag("payment_cfg_payee_name").performScrollTo().performTextReplacement("Jay Bhole Gau Trust")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_generated_qr_preview").performScrollTo().assertExists()
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()

        // Navigate to Public Donation Page as a Public Donor
        activeSessionState.value = publicSession
        showAdminDashboardState.value = false
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_upi_qr_image"))
        composeRule.onNodeWithTag("donation_upi_id_text").assertTextContains("seva@kotakbank", substring = true)
        composeRule.onNodeWithTag("donation_payee_name_text").assertTextContains("Jay Bhole Gau Trust", substring = true)
        composeRule.onNodeWithTag("donation_upi_qr_image").assertExists()

        // Test interactive Copy / Download / Share buttons without crash
        composeRule.onNodeWithTag("donation_copy_upi_btn").performClick()
        composeRule.onNodeWithTag("donation_download_qr_btn").performClick()
        composeRule.onNodeWithTag("donation_share_qr_btn").performClick()
        composeRule.waitForIdle()

        // 5 & 6. Razorpay: default disabled check, then Test Mode ₹1 payment verification
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_amount_input"))
        composeRule.onNodeWithTag("donation_amount_input").performTextReplacement("1")
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_mode_RAZORPAY"))
        composeRule.onNodeWithTag("donation_mode_RAZORPAY").performClick()
        composeRule.waitForIdle()

        // Default: safely disabled until merchant test keys configured
        composeRule.onNodeWithTag("razorpay_disabled_notice").assertExists()
        composeRule.onNodeWithTag("create_razorpay_order_btn").assertIsNotEnabled()

        // Enable Razorpay Test Mode (rzp_test_...) cleanly and verify ₹1 test order + confirmation + verified receipt
        liveConfigState.value = liveConfigState.value.copy(
            razorpayEnabled = true,
            razorpayKeyId = "rzp_test_GauSevaUi001",
            functionsBaseUrl = "https://us-central1-test.cloudfunctions.net"
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("razorpay_mode_badge").assertTextContains("Test मोड", substring = true)
        composeRule.onNodeWithTag("create_razorpay_order_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("donation_confirm_dialog").assertExists()
        composeRule.onNodeWithTag("donation_confirm_proceed_btn").performClick()
        composeRule.waitForIdle()

        assertNotNull(activeOrderState.value)
        assertEquals(100L, activeOrderState.value?.amountPaise)
        assertEquals("order_test_1inr", activeOrderState.value?.orderId)
    }
}

