package com.example.data.repository

import android.util.Log
import com.example.core.AppLanguage
import com.example.core.ensureAppCheckInitialized
import com.example.core.fetchValidAppCheckToken
import com.example.data.model.Donation
import com.example.data.model.UserSession
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class GatewayOrderResult(
    val ok: Boolean,
    val httpStatus: Int,
    val errorCode: String = "",
    val message: String = "",
    val donationId: String = "",
    val orderId: String = "",
    val razorpayKeyId: String = "",
    val amountPaise: Long = 0L,
    val receiptNumber: String = "",
    val checkoutUrl: String = "",
    val dynamicQrEnabled: Boolean = false,
    val qrId: String = "",
    val qrImageUrl: String = "",
    val upiQrString: String = ""
)

data class GatewayVerifyResult(
    val ok: Boolean,
    val httpStatus: Int,
    val errorCode: String = "",
    val message: String = "",
    val paymentStatus: String = "",
    val receiptNumber: String = "",
    val receiptId: String = ""
)

/**
 * Production payment-gateway HTTP client communicating with Firebase Cloud Functions:
 * - `createDonationOrder`
 * - `verifyDonationPayment`
 * - `submitUpiOrManualDonation`
 * - `reconcileOrRefundDonation`
 *
 * Security guarantees:
 * - Zero Razorpay Secret or Webhook Secret stored in the Android client.
 * - Attaches live Firebase Auth ID Token + Firebase App Check JWT (`X-Firebase-AppCheck`).
 * - Never fakes payment success when endpoints are undeployed (HTTP 404) or Razorpay
 *   merchant credentials are missing (`MERCHANT_NOT_CONFIGURED`).
 */
class DonationPaymentGatewayRepository(
    private val idTokenProvider: suspend () -> Result<String> = { fetchLiveFirebaseIdTokenForPayment() },
    private val appCheckTokenProvider: suspend () -> Result<String> = { fetchLiveAppCheckTokenForPayment() },
    private val httpPostExecutor: suspend (
        url: String,
        headers: Map<String, String>,
        jsonBody: String
    ) -> DiagnosticHttpResponse = { url, headers, body -> executePaymentHttpsPost(url, headers, body) }
) {
    suspend fun createDonationOrder(
        baseUrl: String,
        donation: Donation,
        idempotencyKey: String,
        language: AppLanguage,
        requestDynamicQr: Boolean = true
    ): GatewayOrderResult = withContext(Dispatchers.IO) {
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("amountInr", donation.amountInr)
            put("donorName", donation.donorName)
            put("donorPhone", donation.donorPhone)
            put("donorEmail", donation.donorEmail)
            put("donorCity", donation.donorCity)
            put("purpose", donation.purpose)
            put("anonymous", donation.anonymous)
            put("idempotencyKey", idempotencyKey)
            put("requestDynamicQr", requestDynamicQr)
        }.toString()

        val resp = callAuthedFunction("$cleanBase/createDonationOrder", payload)
            ?: return@withContext GatewayOrderResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                message = if (language == AppLanguage.HINDI) {
                    "ऑनलाइन गेटवे ऑर्डर बनाने के लिए लॉगिन और App Check सत्यापन आवश्यक है।"
                } else {
                    "Sign-in and App Check verification are required to create a payment order."
                }
            )

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val ok = resp.statusCode in 200..299 && (json?.optBoolean("ok", false) == true)
        val errorCode = extractErrorCode(json)
        val serverMsg = extractLocalizedMessage(json, language)
        GatewayOrderResult(
            ok = ok,
            httpStatus = resp.statusCode,
            errorCode = errorCode,
            message = when {
                ok -> serverMsg.ifBlank {
                    if (language == AppLanguage.HINDI) "सुरक्षित भुगतान ऑर्डर तैयार है।" else "Payment order created."
                }
                resp.statusCode == 404 -> if (language == AppLanguage.HINDI) {
                    "भुगतान गेटवे सेवा (Cloud Function) अभी सर्वर पर तैनात नहीं है। कृपया UPI QR से दान करें।"
                } else {
                    "Payment gateway Cloud Function is not deployed yet. Please donate via UPI QR."
                }
                errorCode == "MERCHANT_NOT_CONFIGURED" -> if (language == AppLanguage.HINDI) {
                    "गौशाला Razorpay मर्चेंट कुंजी अभी सर्वर पर कॉन्फ़िगर नहीं है। आप UPI QR से दान दर्ज कर सकते हैं।"
                } else {
                    "Goshala Razorpay merchant keys are not configured on server yet. You can donate via UPI QR."
                }
                serverMsg.isNotBlank() -> serverMsg
                else -> "HTTP ${resp.statusCode}"
            },
            donationId = json?.optString("donationId").orEmpty(),
            orderId = json?.optString("orderId").orEmpty(),
            razorpayKeyId = json?.optString("razorpayKeyId")?.trim()
                ?.ifBlank { json.optString("keyId").trim() }
                .orEmpty(),
            amountPaise = json?.optLong("amountPaise", 0L) ?: 0L,
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            checkoutUrl = json?.optString("checkoutUrl").orEmpty(),
            dynamicQrEnabled = json?.optBoolean("dynamicQrEnabled", false) == true,
            qrId = json?.optString("qrId").orEmpty(),
            qrImageUrl = json?.optString("qrImageUrl").orEmpty(),
            upiQrString = json?.optString("upiQrString").orEmpty()
        )
    }

    suspend fun verifyDonationPayment(
        baseUrl: String,
        donationId: String,
        orderId: String,
        paymentId: String,
        signature: String,
        language: AppLanguage
    ): GatewayVerifyResult = withContext(Dispatchers.IO) {
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("donationId", donationId)
            put("orderId", orderId)
            put("paymentId", paymentId)
            put("signature", signature)
        }.toString()

        val resp = callAuthedFunction("$cleanBase/verifyDonationPayment", payload)
            ?: return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                message = if (language == AppLanguage.HINDI) {
                    "भुगतान सत्यापन के लिए लॉगिन और App Check आवश्यक है।"
                } else {
                    "Sign-in and App Check verification are required."
                }
            )

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val paymentStatus = json?.optString("paymentStatus").orEmpty()
        val isVerifiedFlag = (json?.optBoolean("verified", false) == true) ||
            (json?.optBoolean("ok", false) == true && paymentStatus == "VERIFIED_SUCCESS")
        val ok = resp.statusCode in 200..299 && isVerifiedFlag
        GatewayVerifyResult(
            ok = ok,
            httpStatus = resp.statusCode,
            errorCode = extractErrorCode(json),
            message = extractLocalizedMessage(json, language).ifBlank {
                if (ok) {
                    if (language == AppLanguage.HINDI) "भुगतान सत्यापित हो गया। डिजिटल रसीद तैयार है।" else "Payment verified. Digital receipt unlocked."
                } else {
                    if (language == AppLanguage.HINDI) "भुगतान सत्यापन पूरा नहीं हो सका (HTTP ${resp.statusCode})।" else "Payment verification failed (HTTP ${resp.statusCode})."
                }
            },
            paymentStatus = paymentStatus,
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            receiptId = json?.optString("receiptId").orEmpty()
        )
    }

    suspend fun reportPaymentFailure(
        baseUrl: String,
        donationId: String,
        orderId: String,
        paymentId: String = "",
        failureReason: String,
        language: AppLanguage
    ): GatewayVerifyResult = withContext(Dispatchers.IO) {
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("donationId", donationId)
            put("orderId", orderId)
            if (paymentId.isNotBlank()) put("paymentId", paymentId)
            put("paymentFailed", true)
            put("failureReason", failureReason.trim().take(240))
        }.toString()

        val resp = callAuthedFunction("$cleanBase/verifyDonationPayment", payload)
            ?: return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                message = if (language == AppLanguage.HINDI) {
                    "असफल भुगतान स्थिति दर्ज करने के लिए लॉगिन आवश्यक है।"
                } else {
                    "Sign-in required to record failed payment attempt."
                }
            )

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val paymentStatus = json?.optString("paymentStatus").orEmpty().ifBlank { "FAILED" }
        return@withContext GatewayVerifyResult(
            ok = false,
            httpStatus = resp.statusCode,
            errorCode = extractErrorCode(json).ifBlank { "PAYMENT_FAILED" },
            message = extractLocalizedMessage(json, language).ifBlank {
                if (language == AppLanguage.HINDI) {
                    "ऑनलाइन भुगतान पूरा नहीं हो सका। आप पुनः प्रयास कर सकते हैं।"
                } else {
                    "Online payment was not completed. You may retry."
                }
            },
            paymentStatus = paymentStatus,
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            receiptId = json?.optString("receiptId").orEmpty()
        )
    }

    suspend fun reportPaymentCancelled(
        baseUrl: String,
        donationId: String,
        orderId: String,
        reason: String,
        language: AppLanguage
    ): GatewayVerifyResult = withContext(Dispatchers.IO) {
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("donationId", donationId)
            put("orderId", orderId)
            put("paymentCancelled", true)
            put("failureReason", reason.trim().take(240))
        }.toString()

        val resp = callAuthedFunction("$cleanBase/verifyDonationPayment", payload)
            ?: return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                paymentStatus = "CANCELLED",
                message = if (language == AppLanguage.HINDI) {
                    "भुगतान रद्द करने के लिए लॉगिन आवश्यक है।"
                } else {
                    "Sign-in required to cancel payment."
                }
            )
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val paymentStatus = json?.optString("paymentStatus").orEmpty().ifBlank { "CANCELLED" }
        GatewayVerifyResult(
            ok = false,
            httpStatus = resp.statusCode,
            errorCode = extractErrorCode(json).ifBlank { "PAYMENT_CANCELLED" },
            message = extractLocalizedMessage(json, language).ifBlank {
                if (language == AppLanguage.HINDI) "भुगतान रद्द किया गया (CANCELLED)।" else "Payment cancelled."
            },
            paymentStatus = paymentStatus,
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            receiptId = json?.optString("receiptId").orEmpty()
        )
    }

    suspend fun checkDonationStatus(
        baseUrl: String,
        donationId: String,
        language: AppLanguage
    ): GatewayVerifyResult = withContext(Dispatchers.IO) {
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("donationId", donationId)
        }.toString()

        val resp = callAuthedFunction("$cleanBase/checkDonationPaymentStatus", payload)
            ?: return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                message = if (language == AppLanguage.HINDI) {
                    "स्थिति जाँचने के लिए लॉगिन और App Check आवश्यक है।"
                } else {
                    "Sign-in and App Check required to check payment status."
                }
            )
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val paymentStatus = json?.optString("paymentStatus").orEmpty()
        val verified = (json?.optBoolean("verified", false) == true) || paymentStatus == "VERIFIED_SUCCESS"
        GatewayVerifyResult(
            ok = resp.statusCode in 200..299 && verified,
            httpStatus = resp.statusCode,
            errorCode = extractErrorCode(json),
            message = extractLocalizedMessage(json, language).ifBlank {
                if (verified) {
                    if (language == AppLanguage.HINDI) "भुगतान सत्यापित हो गया।" else "Payment verified."
                } else {
                    if (language == AppLanguage.HINDI) "वर्तमान स्थिति: $paymentStatus" else "Current status: $paymentStatus"
                }
            },
            paymentStatus = paymentStatus,
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            receiptId = json?.optString("donationId").orEmpty()
        )
    }

    suspend fun reconcileOrRefundOnServer(
        baseUrl: String,
        session: UserSession,
        donationId: String,
        action: String,
        refundRef: String = "",
        reason: String = "",
        language: AppLanguage
    ): GatewayVerifyResult = withContext(Dispatchers.IO) {
        if (session.role != com.example.data.model.UserRole.ADMIN) {
            return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 403,
                errorCode = "ADMIN_ONLY",
                message = if (language == AppLanguage.HINDI) "यह कार्य केवल Admin के लिए है।" else "Admin permission required."
            )
        }
        val cleanBase = normalizeFunctionsBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("donationId", donationId)
            put("action", action)
            if (refundRef.isNotBlank()) {
                put("refundRef", refundRef)
                put("externalRef", refundRef)
            }
            if (reason.isNotBlank()) put("reason", reason)
        }.toString()

        val resp = callAuthedFunction("$cleanBase/reconcileOrRefundDonation", payload)
            ?: return@withContext GatewayVerifyResult(
                ok = false,
                httpStatus = 401,
                errorCode = "AUTH_REQUIRED",
                message = "Admin token unavailable"
            )

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val ok = resp.statusCode in 200..299 && (json?.optBoolean("ok", false) == true)
        GatewayVerifyResult(
            ok = ok,
            httpStatus = resp.statusCode,
            errorCode = extractErrorCode(json),
            message = extractLocalizedMessage(json, language),
            paymentStatus = json?.optString("paymentStatus").orEmpty(),
            receiptNumber = json?.optString("receiptNumber").orEmpty(),
            receiptId = json?.optString("receiptId").orEmpty()
        )
    }

    private suspend fun callAuthedFunction(url: String, jsonBody: String): DiagnosticHttpResponse? {
        val idToken = runCatching { idTokenProvider() }.getOrNull()?.getOrNull()?.trim().orEmpty()
        val appCheck = runCatching { appCheckTokenProvider() }.getOrNull()?.getOrNull()?.trim().orEmpty()
        if (idToken.isBlank() || appCheck.isBlank()) {
            Log.w(TAG, "Skipping payment Cloud Function call ($url): missing auth/appCheck token")
            return null
        }
        val headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "Authorization" to "Bearer $idToken",
            "X-Firebase-AppCheck" to appCheck
        )
        return runCatching { httpPostExecutor(url, headers, jsonBody) }
            .getOrElse { err ->
                DiagnosticHttpResponse(
                    statusCode = 0,
                    body = JSONObject().apply {
                        put("ok", false)
                        put("code", "NETWORK_ERROR")
                        put("message", err.message ?: "Network error")
                    }.toString()
                )
            }
    }

    companion object {
        private const val TAG = "DonationGatewayRepo"
        const val DEFAULT_FUNCTIONS_BASE_URL = "https://us-central1-gen-lang-client-0821187064.cloudfunctions.net"

        fun normalizeFunctionsBaseUrl(raw: String): String {
            val cleaned = raw.trim().trimEnd('/')
            return if (cleaned.startsWith("https://", ignoreCase = true)) cleaned else DEFAULT_FUNCTIONS_BASE_URL
        }

        fun extractErrorCode(json: JSONObject?): String {
            if (json == null) return ""
            val code = json.optString("code").trim()
            if (code.isNotBlank()) return code
            return json.optString("error").trim()
        }

        fun extractLocalizedMessage(json: JSONObject?, language: AppLanguage): String {
            if (json == null) return ""
            val primaryKey = if (language == AppLanguage.HINDI) "messageHi" else "messageEn"
            val primary = json.optString(primaryKey).trim()
            if (primary.isNotBlank()) return primary
            val generic = json.optString("message").trim()
            if (generic.isNotBlank()) return generic
            val secondaryKey = if (language == AppLanguage.HINDI) "messageEn" else "messageHi"
            return json.optString(secondaryKey).trim()
        }

        suspend fun fetchLiveFirebaseIdTokenForPayment(): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val user = FirebaseAuth.getInstance().currentUser
                    ?: throw IllegalStateException("No authenticated Firebase user")
                val tokenResult = user.getIdToken(false).await()
                val token = tokenResult.token?.trim().orEmpty()
                if (token.isBlank()) throw IllegalStateException("Empty ID token")
                token
            }
        }

        suspend fun fetchLiveAppCheckTokenForPayment(): Result<String> = withContext(Dispatchers.IO) {
            ensureAppCheckInitialized()
            fetchValidAppCheckToken(forceRefreshOnInvalid = false)
        }

        suspend fun executePaymentHttpsPost(
            url: String,
            headers: Map<String, String>,
            jsonBody: String
        ): DiagnosticHttpResponse = withContext(Dispatchers.IO) {
            val conn = (URL(url).openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                conn.outputStream.use { os ->
                    os.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
                }.orEmpty()
                DiagnosticHttpResponse(statusCode = code, body = body)
            } finally {
                conn.disconnect()
            }
        }
    }
}
