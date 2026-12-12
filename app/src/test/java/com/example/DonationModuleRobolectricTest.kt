package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.QrAndExportUtils
import com.example.data.model.*
import com.example.data.repository.DiagnosticHttpResponse
import com.example.data.repository.DonationPaymentGatewayRepository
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
class DonationModuleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `preset amounts validation and idempotency key enforce domain rules`() {
        assertEquals(listOf(51L, 101L, 251L, 501L, 1100L, 2100L), Donation.PRESET_AMOUNTS)

        // Non-anonymous requires name
        val missingNameErr = DonationPaymentHelper.validateDonationInput(
            amountInr = 501.0,
            donorName = " ",
            donorPhone = "9876543210",
            donorEmail = "devotee@example.com",
            anonymous = false,
            isHindi = true
        )
        assertNotNull(missingNameErr)

        // Anonymous allows blank name
        val anonOk = DonationPaymentHelper.validateDonationInput(
            amountInr = 1100.0,
            donorName = "",
            donorPhone = "9876543210",
            donorEmail = "",
            anonymous = true,
            isHindi = true
        )
        assertNull(anonOk)

        // Invalid amount rejected
        val invalidAmt = DonationPaymentHelper.validateDonationInput(
            amountInr = 0.0,
            donorName = "राम शर्मा",
            donorPhone = "9876543210",
            donorEmail = "",
            anonymous = false,
            isHindi = false
        )
        assertNotNull(invalidAmt)

        // Invalid phone rejected
        val badPhone = DonationPaymentHelper.validateDonationInput(
            amountInr = 501.0,
            donorName = "राम शर्मा",
            donorPhone = "123",
            donorEmail = "",
            anonymous = false,
            isHindi = false
        )
        assertNotNull(badPhone)

        // Invalid email rejected
        val badEmail = DonationPaymentHelper.validateDonationInput(
            amountInr = 501.0,
            donorName = "राम शर्मा",
            donorPhone = "",
            donorEmail = "not-an-email",
            anonymous = false,
            isHindi = false
        )
        assertNotNull(badEmail)

        // Idempotency key deterministic per nonce & safe characters
        val k1 = DonationPaymentHelper.buildIdempotencyKey("user_1", 501.0, "GAU_SEVA", "nonce-abc")
        val k2 = DonationPaymentHelper.buildIdempotencyKey("user_1", 501.0, "GAU_SEVA", "nonce-abc")
        val k3 = DonationPaymentHelper.buildIdempotencyKey("user_1", 501.0, "GAU_SEVA", "nonce-xyz")
        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
    }

    @Test
    fun `analytics summary counts only unarchived verified donations across total today month year`() {
        val donations = listOf(
            Donation(id = "d1", amountInr = 501.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2026-12-01"),
            Donation(id = "d2", amountInr = 1100.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2026-12-01"),
            Donation(id = "d3", amountInr = 251.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2026-12-05"),
            Donation(id = "d4", amountInr = 2100.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2026-11-15"),
            Donation(id = "d5", amountInr = 5000.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2025-12-01"),
            Donation(id = "d6", amountInr = 999.0, paymentStatus = "PENDING_VERIFICATION", dateStr = "2026-12-01"),
            Donation(id = "d7", amountInr = 777.0, paymentStatus = "FAILED", dateStr = "2026-12-01"),
            Donation(id = "d8", amountInr = 333.0, paymentStatus = "REFUNDED", dateStr = "2026-12-01"),
            Donation(id = "d9", amountInr = 10000.0, paymentStatus = "VERIFIED_SUCCESS", dateStr = "2026-12-01", archived = true)
        )

        val summary = DonationAnalyticsHelper.computeSummary(donations, todayIso = "2026-12-01")
        assertEquals(8952.0, summary.totalVerifiedInr, 0.01)
        assertEquals(1601.0, summary.todayVerifiedInr, 0.01)
        assertEquals(1852.0, summary.monthVerifiedInr, 0.01)
        assertEquals(3952.0, summary.yearVerifiedInr, 0.01)
        assertEquals(5, summary.verifiedCount)
        assertEquals(1, summary.pendingCount)
        assertEquals(1, summary.failedCount)
        assertEquals(1, summary.refundedCount)
    }

    @Test
    fun `receipt pdf export and whatsapp text strictly lock unverified donations and mask anonymous donors`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        listOf("PENDING_VERIFICATION", "FAILED", "REFUNDED").forEach { lockedStatus ->
            val unverified = Donation(
                id = "don_$lockedStatus",
                donorName = "रमेश पाटीदार",
                amountInr = 501.0,
                paymentStatus = lockedStatus,
                receiptNumber = "JBGS-DON-LOCK"
            )
            assertFalse("Receipt must be locked for $lockedStatus", unverified.isReceiptUnlocked())
            val res = QrAndExportUtils.exportDonationReceiptPdf(context, unverified, AppLanguage.HINDI)
            assertTrue("PDF generation must fail for $lockedStatus", res.isFailure)
        }

        val anonVerified = Donation(
            id = "don_anon_ok",
            donorName = "सीक्रेट भक्त",
            donorPhone = "9999988888",
            donorCity = "इंदौर",
            anonymous = true,
            amountInr = 2100.0,
            paymentMode = "RAZORPAY",
            paymentId = "pay_LiveTest123",
            orderId = "order_LiveTest123",
            paymentStatus = "VERIFIED_SUCCESS",
            receiptNumber = "JBGS-DON-2026-0001",
            dateStr = "2026-12-01"
        )
        assertTrue(anonVerified.isReceiptUnlocked())

        val waTextHi = QrAndExportUtils.buildDonationReceiptWhatsAppText(anonVerified, AppLanguage.HINDI)
        assertFalse("Anonymous WhatsApp text must NOT leak real donor name", waTextHi.contains("सीक्रेट भक्त"))
        assertTrue(waTextHi.contains("गुप्त दाता"))
        assertTrue(waTextHi.contains("JBGS-DON-2026-0001"))

        val pageBitmap = android.graphics.Bitmap.createBitmap(595, 842, android.graphics.Bitmap.Config.ARGB_8888)
        val drawnTexts = mutableListOf<String>()
        val canvas = object : android.graphics.Canvas(pageBitmap) {
            override fun drawText(text: String, x: Float, y: Float, paint: android.graphics.Paint) {
                drawnTexts.add(text)
                super.drawText(text, x, y, paint)
            }
        }
        QrAndExportUtils.drawDonationReceiptOnCanvas(
            canvas = canvas,
            pageWidth = 595,
            pageHeight = 842,
            context = context,
            donation = anonVerified,
            language = AppLanguage.HINDI
        )
        val renderedReceipt = drawnTexts.joinToString(" | ")
        assertTrue("Verified receipt must contain Goshala title", renderedReceipt.contains("जय भोले गौशाला"))
        assertTrue("Verified receipt must contain receipt number", renderedReceipt.contains("JBGS-DON-2026-0001"))
        assertTrue("Verified receipt must show anonymous label", renderedReceipt.contains("गुप्त दाता"))
        assertTrue("Verified receipt must show amount ₹2100", renderedReceipt.contains("₹2100"))
        assertTrue("Verified receipt must show Payment ID", renderedReceipt.contains("pay_LiveTest123"))
        assertFalse("Anonymous PDF receipt must NOT leak real donor name", renderedReceipt.contains("सीक्रेट भक्त"))
        assertFalse("Anonymous PDF receipt must NOT leak donor phone", renderedReceipt.contains("9999988888"))
        assertFalse("Anonymous PDF receipt must NOT leak donor city", renderedReceipt.contains("इंदौर"))
    }

    @Test
    fun `payment gateway repository handles missing auth undeployed 404 merchant config and signature verification`() = runBlocking {
        val sampleDonation = Donation(
            donorName = "मोहन पटेल",
            donorPhone = "9876501234",
            purpose = "GAU_SEVA",
            amountInr = 501.0
        )

        // 1. Missing auth/app check tokens -> AUTH_REQUIRED
        val unauthedRepo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.failure(IllegalStateException("signed out")) },
            appCheckTokenProvider = { Result.success("appcheck_ok") },
            httpPostExecutor = { _, _, _ -> error("Should not hit network") }
        )
        val unauthedOrder = unauthedRepo.createDonationOrder(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donation = sampleDonation,
            idempotencyKey = "idem_1",
            language = AppLanguage.HINDI
        )
        assertFalse(unauthedOrder.ok)
        assertEquals("AUTH_REQUIRED", unauthedOrder.errorCode)

        // 2. HTTP 404 (undeployed Cloud Function) -> honest failure
        val undeployedRepo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.success("id_tok") },
            appCheckTokenProvider = { Result.success("appcheck_tok") },
            httpPostExecutor = { _, _, _ -> DiagnosticHttpResponse(404, "Not Found") }
        )
        val notDeployedOrder = undeployedRepo.createDonationOrder(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donation = sampleDonation,
            idempotencyKey = "idem_2",
            language = AppLanguage.HINDI
        )
        assertFalse(notDeployedOrder.ok)
        assertEquals(404, notDeployedOrder.httpStatus)

        // 3. HTTP 412 MERCHANT_NOT_CONFIGURED -> honest error code & no fake orderId
        val unconfiguredRepo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.success("id_tok") },
            appCheckTokenProvider = { Result.success("appcheck_tok") },
            httpPostExecutor = { _, _, _ ->
                DiagnosticHttpResponse(412, """{"ok":false,"code":"MERCHANT_NOT_CONFIGURED","message":"Missing secrets"}""")
            }
        )
        val unconfiguredOrder = unconfiguredRepo.createDonationOrder(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donation = sampleDonation,
            idempotencyKey = "idem_3",
            language = AppLanguage.ENGLISH
        )
        assertFalse(unconfiguredOrder.ok)
        assertEquals("MERCHANT_NOT_CONFIGURED", unconfiguredOrder.errorCode)
        assertTrue(unconfiguredOrder.orderId.isBlank())

        // 4. Successful server order + signature verification + Admin-only refund guard
        var lastUrl = ""
        val workingRepo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.success("id_tok") },
            appCheckTokenProvider = { Result.success("appcheck_tok") },
            httpPostExecutor = { url, headers, _ ->
                lastUrl = url
                assertTrue(headers.containsKey("Authorization"))
                assertTrue(headers.containsKey("X-Firebase-AppCheck"))
                when {
                    url.endsWith("/createDonationOrder") -> DiagnosticHttpResponse(
                        200,
                        """{"ok":true,"donationId":"don_123","orderId":"order_rzp_123","razorpayKeyId":"rzp_test_pub","amountPaise":50100,"receiptNumber":"JBGS-DON-99"}"""
                    )
                    url.endsWith("/verifyDonationPayment") -> DiagnosticHttpResponse(
                        200,
                        """{"ok":true,"verified":true,"paymentStatus":"VERIFIED_SUCCESS","receiptNumber":"JBGS-DON-99","receiptId":"don_123"}"""
                    )
                    url.endsWith("/reconcileOrRefundDonation") -> DiagnosticHttpResponse(
                        200,
                        """{"ok":true,"paymentStatus":"REFUNDED","receiptNumber":"JBGS-DON-99"}"""
                    )
                    else -> DiagnosticHttpResponse(404, "{}")
                }
            }
        )

        val orderOk = workingRepo.createDonationOrder(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donation = sampleDonation,
            idempotencyKey = "idem_4",
            language = AppLanguage.HINDI
        )
        assertTrue(orderOk.ok)
        assertEquals("order_rzp_123", orderOk.orderId)
        assertEquals(50100L, orderOk.amountPaise)
        assertTrue(lastUrl.endsWith("/createDonationOrder"))

        val verifyOk = workingRepo.verifyDonationPayment(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donationId = "don_123",
            orderId = "order_rzp_123",
            paymentId = "pay_rzp_123",
            signature = "sig_valid",
            language = AppLanguage.HINDI
        )
        assertTrue(verifyOk.ok)
        assertEquals("VERIFIED_SUCCESS", verifyOk.paymentStatus)

        // Non-admin blocked before HTTP call
        val staffSession = UserSession(uid = "st_1", role = UserRole.STAFF)
        val blockedRefund = workingRepo.reconcileOrRefundOnServer(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            session = staffSession,
            donationId = "don_123",
            action = "MARK_REFUNDED",
            refundRef = "rfnd_1",
            reason = "Duplicate",
            language = AppLanguage.HINDI
        )
        assertFalse(blockedRefund.ok)
        assertEquals(403, blockedRefund.httpStatus)
        assertEquals("ADMIN_ONLY", blockedRefund.errorCode)

        val adminSession = UserSession(uid = "adm_1", role = UserRole.ADMIN)
        val adminRefund = workingRepo.reconcileOrRefundOnServer(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            session = adminSession,
            donationId = "don_123",
            action = "MARK_REFUNDED",
            refundRef = "rfnd_1",
            reason = "Duplicate",
            language = AppLanguage.HINDI
        )
        assertTrue(adminRefund.ok)
        assertEquals("REFUNDED", adminRefund.paymentStatus)
    }

    @Test
    fun `public donation screen blocks unconfigured upi supports cash receiver receipt lock and unlocks verified receipt`() {
        val publicUser = UserSession(
            uid = "pub_u1",
            email = "bhakt@example.com",
            displayName = "गौसेवक भक्त",
            role = UserRole.PUBLIC
        )
        var submittedDonation: Donation? = null
        val existingDonations = listOf(
            Donation(
                id = "don_pending_1",
                donorUid = "pub_u1",
                donorName = "रमेश शर्मा",
                amountInr = 251.0,
                paymentStatus = "PENDING_VERIFICATION",
                paymentProviderRef = "UTR123456",
                receiptNumber = "JBGS-DON-P1",
                dateStr = "2026-12-01"
            ),
            Donation(
                id = "don_verified_1",
                donorUid = "pub_u1",
                donorName = "गीता देवी",
                amountInr = 1100.0,
                paymentStatus = "VERIFIED_SUCCESS",
                paymentMode = "UPI",
                paymentProviderRef = "UTR998877",
                receiptNumber = "JBGS-DON-V1",
                dateStr = "2026-12-01"
            )
        )

        composeRule.setContent {
            GosalaTheme {
                DonationAndAdoptionScreen(
                    language = AppLanguage.HINDI,
                    session = publicUser,
                    cattleList = emptyList(),
                    donationsState = DataUiState.Success(existingDonations),
                    sponsorshipsState = DataUiState.Success(emptyList()),
                    preselectedCattleForSponsor = null,
                    onClearPreselectedCattle = {},
                    onSubmitDonation = { submittedDonation = it },
                    onVerifyDonation = { _, _ -> },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = PublicPaymentConfig(upiVpa = "")
                )
            }
        }
        composeRule.waitForIdle()

        // Unconfigured UPI shows honest warning, blocks UPI submit, hides QR & UTR input
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_upi_not_configured"))
        composeRule.onNodeWithTag("donation_upi_not_configured").assertExists()
        composeRule.onAllNodesWithTag("donation_upi_qr_image").assertCountEquals(0)
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_upi_submit_blocked_notice"))
        composeRule.onNodeWithTag("donation_upi_submit_blocked_notice").assertExists()
        composeRule.onAllNodesWithTag("submit_donation_button").assertCountEquals(0)

        // Unconfigured Razorpay Gateway remains safely disabled until credentials exist
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_mode_RAZORPAY"))
        composeRule.onNodeWithTag("donation_mode_RAZORPAY").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("razorpay_disabled_notice").assertExists()
        composeRule.onNodeWithTag("create_razorpay_order_btn").assertIsNotEnabled()

        // Switch to CASH mode: Choose ₹2,100 preset + Anonymous + Manual Receipt + Cash Receiver Name
        composeRule.onNodeWithTag("donation_mode_CASH").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_preset_2100"))
        composeRule.onNodeWithTag("donation_preset_2100").performScrollTo().performClick()
        composeRule.onNodeWithTag("donation_anonymous_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_ref_input"))
        composeRule.onNodeWithTag("donation_ref_input").performTextInput("REC-402")
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_cash_receiver_input"))
        composeRule.onNodeWithTag("donation_cash_receiver_input").performTextInput("गौशाला कार्यालय")
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("submit_donation_button"))
        composeRule.onNodeWithTag("submit_donation_button").performClick()
        composeRule.waitForIdle()

        val submitted = requireNotNull(submittedDonation)
        assertEquals(2100.0, submitted.amountInr, 0.01)
        assertTrue(submitted.anonymous)
        assertEquals("CASH", submitted.paymentMode)
        assertEquals("REC-402", submitted.paymentProviderRef)
        assertEquals("गौशाला कार्यालय", submitted.cashReceiverName)
        assertEquals("PENDING_VERIFICATION", submitted.paymentStatus)

        // Pending donation keeps PDF & WhatsApp receipt locked
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_receipt_btn_don_pending_1"))
        composeRule.onNodeWithTag("donation_receipt_btn_don_pending_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("receipt_locked_notice").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag("receipt_pdf_download_btn").assertCountEquals(0)
        composeRule.onNodeWithText("बंद करें").performClick()

        // Verified donation unlocks PDF & WhatsApp receipt
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_receipt_btn_don_verified_1"))
        composeRule.onNodeWithTag("donation_receipt_btn_don_verified_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("receipt_pdf_download_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_whatsapp_share_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("बंद करें").performClick()
    }

    @Test
    fun `admin view displays kpi summary configured upi qr enforces utr and validates razorpay test mode settings`() {
        val adminUser = UserSession(
            uid = "admin_1",
            email = "admin@goshala.org",
            displayName = "अध्यक्ष जी",
            role = UserRole.ADMIN
        )
        var verifiedCallback: Pair<String, String>? = null
        var savedConfig: PublicPaymentConfig? = null
        var submittedUpiDonation: Donation? = null
        val donations = listOf(
            Donation(
                id = "don_p",
                donorName = "सुरेश जोशी",
                amountInr = 501.0,
                paymentStatus = "PENDING_VERIFICATION",
                paymentProviderRef = "UTR555111",
                receiptNumber = "JBGS-DON-P9",
                dateStr = "2026-12-01"
            ),
            Donation(
                id = "don_v",
                donorName = "अनीता वर्मा",
                amountInr = 2100.0,
                paymentStatus = "VERIFIED_SUCCESS",
                paymentProviderRef = "pay_123",
                receiptNumber = "JBGS-DON-V9",
                dateStr = QrAndExportUtils.todayIso()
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
                    onSubmitDonation = { submittedUpiDonation = it },
                    onVerifyDonation = { id, status -> verifiedCallback = id to status },
                    onSubmitSponsorship = {},
                    onReviewSponsorship = { _, _ -> },
                    publicPaymentConfig = PublicPaymentConfig(
                        upiVpa = "goshala.test@sbi",
                        upiPayeeName = "Jay Bhole Gosala"
                    ),
                    onSavePublicPaymentConfig = { savedConfig = it }
                )
            }
        }
        composeRule.waitForIdle()

        // Admin KPI card + totals visible
        composeRule.onNodeWithTag("donation_admin_kpi_card").assertIsDisplayed()
        composeRule.onNodeWithTag("kpi_total_donation").assertTextContains("₹2100", substring = true)

        // UPI QR rendered dynamically when VPA is configured & blank UTR rejected
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_upi_qr_image"))
        composeRule.onNodeWithTag("donation_upi_qr_image").assertExists()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("submit_donation_button"))
        composeRule.onNodeWithTag("submit_donation_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNull("Blank UTR must NOT submit UPI donation", submittedUpiDonation)
        composeRule.onNodeWithTag("donation_form_error").performScrollTo().assertExists()

        // Valid UTR submits UPI donation cleanly
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_ref_input"))
        composeRule.onNodeWithTag("donation_ref_input").performTextInput("432198765432")
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("submit_donation_button"))
        composeRule.onNodeWithTag("submit_donation_button").performClick()
        composeRule.waitForIdle()
        assertEquals("432198765432", submittedUpiDonation?.paymentProviderRef)

        // Verify button triggers callback
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_verify_don_p"))
        composeRule.onNodeWithTag("donation_verify_don_p").performClick()
        assertEquals("don_p" to "VERIFIED_SUCCESS", verifiedCallback)

        // Payment Config Dialog updates public UPI VPA and validates Razorpay Test Key
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToIndex(0)
        composeRule.onNodeWithTag("donation_admin_payment_config_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").performTextReplacement("newgoshala@icici")
        composeRule.onNodeWithTag("payment_cfg_rzp_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("payment_cfg_rzp_key").performScrollTo().performTextReplacement("rzp_test_998877aabb")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_rzp_mode_badge").performScrollTo().assertTextContains("Test Mode", substring = true)
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()

        val cfg = requireNotNull(savedConfig)
        assertEquals("newgoshala@icici", cfg.upiVpa)
        assertTrue(cfg.razorpayEnabled)
        assertEquals("rzp_test_998877aabb", cfg.razorpayKeyId)
        assertTrue(cfg.isTestRazorpayMode())
    }

    @Test
    fun `upi uri helper payment failure reporter and admin dashboard payment card work properly`() = runBlocking {
        // 1. Build UPI Intent with tr= transaction reference & reject invalid VPA
        assertEquals("", DonationPaymentHelper.buildUpiPaymentUri("invalid_vpa", "Gosala", 501.0, "Seva"))
        val upiUri = DonationPaymentHelper.buildUpiPaymentUri(
            upiVpa = "jbgs@sbi",
            payeeName = "Jay Bhole Gosala",
            amountInr = 501.0,
            transactionNote = "Gau Seva",
            transactionRef = "JBGS12345"
        )
        assertTrue(upiUri.startsWith("upi://pay?pa=jbgs%40sbi"))
        assertTrue(upiUri.contains("tr=JBGS12345"))

        // 2. Payment gateway repository reports paymentFailed=true cleanly
        var capturedBody = ""
        val repo = DonationPaymentGatewayRepository(
            idTokenProvider = { Result.success("id_tok") },
            appCheckTokenProvider = { Result.success("appcheck_tok") },
            httpPostExecutor = { _, _, body ->
                capturedBody = body
                DiagnosticHttpResponse(200, """{"ok":false,"paymentStatus":"FAILED","messageHi":"असफल दर्ज"}""")
            }
        )
        val failRes = repo.reportPaymentFailure(
            baseUrl = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
            donationId = "don_fail_1",
            orderId = "order_fail_1",
            failureReason = "Donor cancelled checkout",
            language = AppLanguage.HINDI
        )
        assertFalse(failRes.ok)
        assertEquals("FAILED", failRes.paymentStatus)
        assertTrue(capturedBody.contains("\"paymentFailed\":true"))

        // 3. AdminDashboardScreen exposes UPI & Payment Gateway status card + opens config dialog
        var dashboardSavedCfg: PublicPaymentConfig? = null
        val adminSession = UserSession(uid = "adm_dash", displayName = "Admin", role = UserRole.ADMIN)
        composeRule.setContent {
            GosalaTheme {
                com.example.ui.screens.AdminDashboardScreen(
                    language = AppLanguage.HINDI,
                    session = adminSession,
                    cattle = emptyList(),
                    health = emptyList(),
                    feedLogs = emptyList(),
                    staffAccounts = emptyList(),
                    finance = emptyList(),
                    donations = emptyList(),
                    sponsorships = emptyList(),
                    compost = emptyList(),
                    onNavigate = {},
                    onQuickAddCattle = {},
                    onQuickAddFeed = {},
                    onQuickAddExpense = {},
                    publicPaymentConfig = PublicPaymentConfig(upiVpa = ""),
                    onSavePublicPaymentConfig = { dashboardSavedCfg = it }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_dashboard_root").performScrollToNode(hasTestTag("admin_payment_status_card"))
        composeRule.onNodeWithTag("admin_payment_status_card").assertExists()
        composeRule.onNodeWithTag("admin_open_payment_config_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").performScrollTo().performTextReplacement("goshala@sbi")
        composeRule.onNodeWithTag("payment_cfg_bank_holder").performScrollTo().performTextReplacement("Jay Bhole Gosala Samiti")
        composeRule.onNodeWithTag("payment_cfg_bank_name").performScrollTo().performTextReplacement("State Bank of India")
        composeRule.onNodeWithTag("payment_cfg_bank_account").performScrollTo().performTextReplacement("123456789012")
        composeRule.onNodeWithTag("payment_cfg_bank_ifsc").performScrollTo().performTextReplacement("sbin0001234")
        composeRule.onNodeWithTag("payment_cfg_bank_branch").performScrollTo().performTextReplacement("Porsa")
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals("goshala@sbi", dashboardSavedCfg?.upiVpa)
        assertEquals("Jay Bhole Gosala Samiti", dashboardSavedCfg?.bankAccountHolderName)
        assertEquals("State Bank of India", dashboardSavedCfg?.bankName)
        assertEquals("123456789012", dashboardSavedCfg?.bankAccountNumber)
        assertEquals("SBIN0001234", dashboardSavedCfg?.bankIfscCode)
        assertEquals("Porsa", dashboardSavedCfg?.bankBranch)
        assertTrue(dashboardSavedCfg?.hasConfiguredBankDetails() == true)
    }

    @Test
    fun `public donation screen renders bank details uploaded qr actions and respects paymentsEnabled toggle`() {
        val publicUser = UserSession(
            uid = "donor_bank_1",
            displayName = "गौसेवक",
            role = UserRole.PUBLIC
        )
        val fullCfg = PublicPaymentConfig(
            paymentsEnabled = true,
            upiVpa = "goshala@sbi",
            upiPayeeName = "Jay Bhole Gosala Samiti",
            upiQrImageUrl = "https://firebasestorage.googleapis.com/v0/b/test/o/payment_qr%2Fqr.jpg?alt=media",
            bankAccountHolderName = "Jay Bhole Gosala Samiti",
            bankName = "State Bank of India",
            bankAccountNumber = "123456789012",
            bankIfscCode = "SBIN0001234",
            bankBranch = "Porsa, Morena"
        )
        assertTrue(fullCfg.isValidBankIfsc())
        assertTrue(fullCfg.isValidBankAccountNumber())
        assertTrue(fullCfg.hasUploadedQrImage())
        assertTrue(fullCfg.hasOfficialUpiOrQr())
        assertTrue(fullCfg.isUpiAcceptingPayments())
        assertFalse(PublicPaymentConfig(bankIfscCode = "BADIFSC").isValidBankIfsc())
        assertFalse(PublicPaymentConfig(paymentsEnabled = false, razorpayEnabled = true, razorpayKeyId = "rzp_test_123456").hasConfiguredRazorpay())

        val cfgState = androidx.compose.runtime.mutableStateOf(fullCfg)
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
                    publicPaymentConfig = cfgState.value
                )
            }
        }
        composeRule.waitForIdle()

        // Uploaded QR photo + Download/Share buttons + Bank Details card shown when enabled
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_uploaded_qr_image"))
        composeRule.onNodeWithTag("donation_uploaded_qr_image").assertExists()
        composeRule.onNodeWithTag("donation_download_qr_btn").assertExists()
        composeRule.onNodeWithTag("donation_share_qr_btn").assertExists()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_bank_details_card"))
        composeRule.onNodeWithTag("donation_bank_details_card").assertExists()
        composeRule.onNodeWithTag("donation_copy_account_btn").assertExists()
        composeRule.onNodeWithTag("donation_copy_ifsc_btn").assertExists()

        // Disabling payments hides QR/bank/submit and displays paused notice
        cfgState.value = fullCfg.copy(paymentsEnabled = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donations_lazy_list").performScrollToNode(hasTestTag("donation_payments_paused_notice"))
        composeRule.onNodeWithTag("donation_payments_paused_notice").assertExists()
        composeRule.onAllNodesWithTag("donation_uploaded_qr_image").assertCountEquals(0)
        composeRule.onAllNodesWithTag("donation_bank_details_card").assertCountEquals(0)
        composeRule.onAllNodesWithTag("submit_donation_button").assertCountEquals(0)
    }

    @Test
    fun `admin payment config dialog rejects empty upi and qr and keeps dialog open with hindi error on upload failure`() {
        assertFalse(PublicPaymentConfig(upiQrImageUrl = "content://media/external/images/1").hasUploadedQrImage())
        assertFalse(PublicPaymentConfig(upiQrImageUrl = "file:///sdcard/qr.png").hasUploadedQrImage())
        assertTrue(PublicPaymentConfig(upiQrImageUrl = "https://firebasestorage.googleapis.com/v0/b/p/o/payment_qr%2Fqr.png?alt=media").hasUploadedQrImage())

        val adminSession = UserSession(uid = "adm_cfg_1", displayName = "Admin", role = UserRole.ADMIN)
        var shouldFailSave = true
        var saveAttemptCount = 0
        var lastSavedCfg: PublicPaymentConfig? = null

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
                    publicPaymentConfig = PublicPaymentConfig(paymentsEnabled = true, upiVpa = ""),
                    onSavePublicPaymentConfigAsync = { cfg ->
                        saveAttemptCount += 1
                        if (shouldFailSave) {
                            Result.failure(IllegalStateException("UPI QR फोटो Firebase Storage पर अपलोड नहीं हो सकी।"))
                        } else {
                            lastSavedCfg = cfg
                            Result.success(Unit)
                        }
                    }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Open Donation Payment Settings dialog
        composeRule.onNodeWithTag("donation_admin_payment_config_btn").performClick()
        composeRule.waitForIdle()

        // 2. Filling only Bank Details with empty UPI ID & empty QR must show Hindi error and NOT invoke save
        composeRule.onNodeWithTag("payment_cfg_bank_holder").performScrollTo().performTextReplacement("Jay Bhole Gosala Samiti")
        composeRule.onNodeWithTag("payment_cfg_bank_name").performScrollTo().performTextReplacement("State Bank of India")
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, saveAttemptCount)
        composeRule.onNodeWithTag("payment_cfg_error").performScrollTo().assertTextContains("UPI ID", substring = true)

        // 3. Fill valid UPI ID, trigger failing async save -> dialog stays open & shows Hindi error
        composeRule.onNodeWithTag("payment_cfg_upi_vpa").performScrollTo().performTextReplacement("jaybhole@sbi")
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, saveAttemptCount)
        composeRule.onNodeWithTag("payment_cfg_error").performScrollTo().assertTextContains("Firebase Storage", substring = true)
        composeRule.onNodeWithTag("save_payment_cfg_button").assertExists()

        // 4. Retry when save succeeds -> dialog saves & closes cleanly
        shouldFailSave = false
        composeRule.onNodeWithTag("save_payment_cfg_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, saveAttemptCount)
        assertEquals("jaybhole@sbi", lastSavedCfg?.upiVpa)
        composeRule.onAllNodesWithTag("save_payment_cfg_button").assertCountEquals(0)
    }

    @Test
    fun `razorpay checkout webview allows https, handles upi payment schemes externally, and blocks unsafe schemes`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        val checkoutUri = android.net.Uri.parse("https://api.razorpay.com/v1/checkout/embedded")
        assertTrue(com.example.ui.screens.isAllowedWebViewNavigationUri(checkoutUri))
        assertFalse(com.example.ui.screens.handleRazorpayWebViewUri(context, checkoutUri, AppLanguage.HINDI))

        val upiUri = android.net.Uri.parse("upi://pay?pa=test@sbi&pn=JayBhole&am=101&cu=INR")
        assertFalse(com.example.ui.screens.isAllowedWebViewNavigationUri(upiUri))
        assertTrue(com.example.ui.screens.handleRazorpayWebViewUri(context, upiUri, AppLanguage.HINDI))

        val tezUri = android.net.Uri.parse("tez://upi/pay?pa=test@okicici")
        assertTrue(com.example.ui.screens.handleRazorpayWebViewUri(context, tezUri, AppLanguage.HINDI))

        val phonePeUri = android.net.Uri.parse("phonepe://pay?pa=test@ybl")
        assertTrue(com.example.ui.screens.handleRazorpayWebViewUri(context, phonePeUri, AppLanguage.HINDI))

        val fileUri = android.net.Uri.parse("file:///etc/hosts")
        assertFalse(com.example.ui.screens.isAllowedWebViewNavigationUri(fileUri))
        assertTrue(com.example.ui.screens.handleRazorpayWebViewUri(context, fileUri, AppLanguage.HINDI))

        val jsUri = android.net.Uri.parse("javascript:alert(1)")
        assertFalse(com.example.ui.screens.isAllowedWebViewNavigationUri(jsUri))
        assertTrue(com.example.ui.screens.handleRazorpayWebViewUri(context, jsUri, AppLanguage.HINDI))
    }
}


