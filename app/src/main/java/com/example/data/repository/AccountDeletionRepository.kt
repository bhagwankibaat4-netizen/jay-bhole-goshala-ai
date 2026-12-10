package com.example.data.repository

import android.util.Log
import com.example.core.AppLanguage
import com.example.core.ensureAppCheckInitialized
import com.example.core.fetchValidAppCheckToken
import com.example.ui.auth.AuthActionResult
import com.example.ui.auth.AuthValidator
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class AccountAuthProviderKind {
    GOOGLE,
    PASSWORD
}

sealed interface AccountDeletionResult {
    val isAccountLockedOrDeleted: Boolean

    data class Completed(
        val jobId: String,
        val eligibleRole: String,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = true
    }

    data class PendingRetryable(
        val jobId: String,
        val errorCode: String,
        val nextRetryAtMs: Long?,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = true
    }

    data class Escalated(
        val jobId: String,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = true
    }

    data class AdminDeferred(
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = false
    }

    data class ReauthRequired(
        val errorCode: String,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = false
    }

    data class InProgress(
        val jobId: String,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = false
    }

    data class Failure(
        val httpStatus: Int,
        val errorCode: String,
        val messageHi: String,
        val messageEn: String
    ) : AccountDeletionResult {
        override val isAccountLockedOrDeleted: Boolean = false
    }
}

interface AccountDeletionGateway {
    fun supportedProvidersForCurrentUser(): Set<AccountAuthProviderKind>
    suspend fun reauthenticateWithPassword(password: String): AuthActionResult
    suspend fun reauthenticateWithGoogleIdToken(idToken: String): AuthActionResult
    suspend fun deleteMyAccount(language: AppLanguage): AccountDeletionResult
}

/**
 * Production Account Deletion client integrating strictly with Cloud Function `deleteUserAccount`:
 * - Endpoint: `POST {functionsBaseUrl}/deleteUserAccount`
 * - Headers:
 *   - `Content-Type: application/json`
 *   - `Accept: application/json`
 *   - `Authorization: Bearer <fresh Firebase ID Token>`
 *   - `X-Firebase-AppCheck: <Firebase App Check JWT>`
 * - Request Body: `{}` (UID & role are verified server-side strictly from ID token + Firestore).
 */
class AccountDeletionRepository(
    private val auth: FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull(),
    private val functionsBaseUrl: String = DonationPaymentGatewayRepository.DEFAULT_FUNCTIONS_BASE_URL,
    private val idTokenProvider: suspend (Boolean) -> Result<String> = { forceRefresh ->
        fetchLiveFirebaseIdTokenForDeletion(auth, forceRefresh)
    },
    private val appCheckTokenProvider: suspend (Boolean) -> Result<String> = { forceRefresh ->
        fetchLiveAppCheckTokenForDeletion(forceRefresh)
    },
    private val httpPostExecutor: suspend (
        url: String,
        headers: Map<String, String>,
        jsonBody: String
    ) -> DiagnosticHttpResponse = { url, headers, body ->
        DonationPaymentGatewayRepository.executePaymentHttpsPost(url, headers, body)
    }
) : AccountDeletionGateway {

    override fun supportedProvidersForCurrentUser(): Set<AccountAuthProviderKind> {
        return detectSupportedAuthProviders(auth?.currentUser)
    }

    override suspend fun reauthenticateWithPassword(password: String): AuthActionResult =
        withContext(Dispatchers.IO) {
            val user = auth?.currentUser
                ?: return@withContext AuthActionResult.Failure(
                    messageHi = "सत्र समाप्त हो चुका है। कृपया दोबारा लॉगिन करें।",
                    messageEn = "Your session has expired. Please sign in again.",
                    errorCode = "NO_CURRENT_USER"
                )
            val email = user.email?.trim().orEmpty()
            if (email.isBlank()) {
                return@withContext AuthActionResult.Failure(
                    messageHi = "इस खाते पर ईमेल/पासवर्ड उपलब्ध नहीं है।",
                    messageEn = "Email/password is not configured for this account.",
                    errorCode = "MISSING_EMAIL"
                )
            }
            if (password.isBlank()) {
                return@withContext AuthActionResult.Failure(
                    messageHi = "कृपया अपना वर्तमान पासवर्ड दर्ज करें।",
                    messageEn = "Please enter your current password.",
                    errorCode = "EMPTY_PASSWORD"
                )
            }
            try {
                val credential = EmailAuthProvider.getCredential(email, password)
                user.reauthenticate(credential).await()
                user.getIdToken(true).await()
                AuthActionResult.Success(
                    messageHi = "पासवर्ड से पहचान सफलतापूर्वक पुनः सत्यापित हुई।",
                    messageEn = "Identity re-verified successfully with password."
                )
            } catch (e: FirebaseNetworkException) {
                AuthActionResult.Failure(
                    messageHi = "इंटरनेट कनेक्शन नहीं मिल रहा है। नेटवर्क जाँचकर पुनः प्रयास करें।",
                    messageEn = "Network connection unavailable. Please check your internet and try again.",
                    errorCode = "NETWORK_ERROR"
                )
            } catch (e: FirebaseAuthException) {
                if (e.errorCode.equals("ERROR_USER_MISMATCH", ignoreCase = true)) {
                    AuthActionResult.Failure(
                        messageHi = "सत्यापित क्रेडेंशियल वर्तमान खाते से मेल नहीं खाए।",
                        messageEn = "The provided credentials do not match the signed-in account.",
                        errorCode = e.errorCode
                    )
                } else {
                    AuthValidator.mapAuthErrorCode(e.errorCode, e.localizedMessage)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Password re-authentication failed: ${e.javaClass.simpleName}")
                AuthActionResult.Failure(
                    messageHi = "पासवर्ड सत्यापन पूरा नहीं हो सका। कृपया सही पासवर्ड दर्ज करें।",
                    messageEn = "Password re-authentication failed. Please verify your password and retry.",
                    errorCode = "REAUTH_FAILED"
                )
            }
        }

    override suspend fun reauthenticateWithGoogleIdToken(idToken: String): AuthActionResult =
        withContext(Dispatchers.IO) {
            val user = auth?.currentUser
                ?: return@withContext AuthActionResult.Failure(
                    messageHi = "सत्र समाप्त हो चुका है। कृपया दोबारा लॉगिन करें।",
                    messageEn = "Your session has expired. Please sign in again.",
                    errorCode = "NO_CURRENT_USER"
                )
            if (idToken.isBlank()) {
                return@withContext AuthActionResult.Failure(
                    messageHi = "Google सत्यापन टोकन प्राप्त नहीं हुआ।",
                    messageEn = "Could not obtain Google authentication token.",
                    errorCode = "EMPTY_GOOGLE_TOKEN"
                )
            }
            try {
                val credential = GoogleAuthProvider.getCredential(idToken, null)
                user.reauthenticate(credential).await()
                user.getIdToken(true).await()
                AuthActionResult.Success(
                    messageHi = "Google खाते से पहचान सफलतापूर्वक पुनः सत्यापित हुई।",
                    messageEn = "Identity re-verified successfully with Google."
                )
            } catch (e: FirebaseNetworkException) {
                AuthActionResult.Failure(
                    messageHi = "इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया नेटवर्क जाँचें।",
                    messageEn = "Network error during Google verification. Please try again.",
                    errorCode = "NETWORK_ERROR"
                )
            } catch (e: FirebaseAuthException) {
                val code = e.errorCode
                if (code.equals("ERROR_USER_MISMATCH", ignoreCase = true) ||
                    code.equals("ERROR_CREDENTIAL_ALREADY_IN_USE", ignoreCase = true)
                ) {
                    AuthActionResult.Failure(
                        messageHi = "कृपया वही Google खाता चुनें जिससे आप इस समय लॉगिन हैं।",
                        messageEn = "Please select the same Google account you are currently signed in with.",
                        errorCode = code
                    )
                } else {
                    AuthValidator.mapAuthErrorCode(code, e.localizedMessage)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Google re-authentication failed: ${e.javaClass.simpleName}")
                AuthActionResult.Failure(
                    messageHi = "Google पुनः सत्यापन पूरा नहीं हो सका। कृपया पुनः प्रयास करें।",
                    messageEn = "Google re-authentication failed. Please try again.",
                    errorCode = "GOOGLE_REAUTH_FAILED"
                )
            }
        }

    override suspend fun deleteMyAccount(language: AppLanguage): AccountDeletionResult =
        withContext(Dispatchers.IO) {
            val endpoint = "${DonationPaymentGatewayRepository.normalizeFunctionsBaseUrl(functionsBaseUrl)}/$ENDPOINT_NAME"
            var forceAppCheckRefresh = false

            for (attempt in 0 until 2) {
                val idToken = runCatching { idTokenProvider(true) }.getOrNull()?.getOrNull()?.trim().orEmpty()
                if (idToken.isBlank()) {
                    return@withContext AccountDeletionResult.ReauthRequired(
                        errorCode = "UNAUTHENTICATED",
                        messageHi = "सत्र टोकन उपलब्ध नहीं है। कृपया पुनः सत्यापन करें।",
                        messageEn = "Session ID token unavailable. Please re-authenticate and retry."
                    )
                }

                val appCheckToken = runCatching { appCheckTokenProvider(forceAppCheckRefresh) }
                    .getOrNull()?.getOrNull()?.trim().orEmpty()
                if (appCheckToken.isBlank()) {
                    return@withContext AccountDeletionResult.Failure(
                        httpStatus = 401,
                        errorCode = "APP_CHECK_INVALID_OR_MISSING",
                        messageHi = "Firebase App Check सत्यापन अभी उपलब्ध नहीं है। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।",
                        messageEn = "Firebase App Check verification is unavailable. Please check your connection and retry."
                    )
                }

                val headers = mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                    "Authorization" to "Bearer $idToken",
                    "X-Firebase-AppCheck" to appCheckToken
                )

                val resp = runCatching {
                    httpPostExecutor(endpoint, headers, "{}")
                }.getOrElse { err ->
                    Log.w(TAG, "Account deletion network failure: ${err.javaClass.simpleName}")
                    return@withContext AccountDeletionResult.Failure(
                        httpStatus = 0,
                        errorCode = "NETWORK_ERROR",
                        messageHi = "इंटरनेट कनेक्शन या सर्वर से संपर्क नहीं हो सका। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।",
                        messageEn = "Network error while contacting account deletion service. Please try again."
                    )
                }

                val parsed = parseAccountDeletionResponse(resp.statusCode, resp.body)
                val shouldRetryAppCheck = attempt == 0 &&
                    resp.statusCode == 401 &&
                    parsed is AccountDeletionResult.Failure &&
                    parsed.errorCode == "APP_CHECK_INVALID_OR_MISSING"

                if (shouldRetryAppCheck) {
                    forceAppCheckRefresh = true
                    continue
                }
                return@withContext parsed
            }

            AccountDeletionResult.Failure(
                httpStatus = 401,
                errorCode = "APP_CHECK_INVALID_OR_MISSING",
                messageHi = "Firebase App Check सत्यापन असफल रहा। कृपया ऐप पुनः खोलकर प्रयास करें।",
                messageEn = "Firebase App Check verification failed. Please reopen the app and try again."
            )
        }

    companion object {
        private const val TAG = "AccountDeletionRepo"
        const val ENDPOINT_NAME = "deleteUserAccount"
        const val WEB_DELETE_ACCOUNT_URL = "https://gen-lang-client-0821187064.web.app/delete-account"

        fun detectSupportedAuthProviders(user: FirebaseUser?): Set<AccountAuthProviderKind> {
            if (user == null) return emptySet()
            val out = linkedSetOf<AccountAuthProviderKind>()
            user.providerData.forEach { info ->
                when (info.providerId) {
                    GoogleAuthProvider.PROVIDER_ID -> out += AccountAuthProviderKind.GOOGLE
                    EmailAuthProvider.PROVIDER_ID -> out += AccountAuthProviderKind.PASSWORD
                }
            }
            return out
        }

        fun parseAccountDeletionResponse(httpStatus: Int, responseBody: String): AccountDeletionResult {
            val json = runCatching { JSONObject(responseBody) }.getOrNull()
            val ok = json?.optBoolean("ok", false) == true
            val statusStr = json?.optString("status").orEmpty().trim().uppercase()
            val code = json?.optString("code")?.trim()
                ?.ifBlank { json.optString("error").trim() }
                .orEmpty()
                .uppercase()
            val jobId = json?.optString("jobId").orEmpty().trim()
            val role = json?.optString("eligibleRole").orEmpty().trim().uppercase()
            val nextRetryAtMs = if (json != null && json.has("nextRetryAtMs") && !json.isNull("nextRetryAtMs")) {
                json.optLong("nextRetryAtMs", 0L).takeIf { it > 0L }
            } else {
                null
            }
            val msgHi = json?.optString("messageHi").orEmpty().trim()
            val msgEn = json?.optString("messageEn").orEmpty().trim()
            val fallbackGeneric = json?.optString("message").orEmpty().trim()

            return when {
                httpStatus in 200..299 && (ok || statusStr == "COMPLETED") && statusStr != "FAILED_RETRYABLE" -> {
                    AccountDeletionResult.Completed(
                        jobId = jobId,
                        eligibleRole = role,
                        messageHi = msgHi.ifBlank {
                            fallbackGeneric.ifBlank { "आपका खाता और व्यक्तिगत विवरण सुरक्षित रूप से हटा दिए गए हैं।" }
                        },
                        messageEn = msgEn.ifBlank {
                            fallbackGeneric.ifBlank { "Your account and personal details have been securely deleted." }
                        }
                    )
                }

                httpStatus == 202 || statusStr == "FAILED_RETRYABLE" -> {
                    AccountDeletionResult.PendingRetryable(
                        jobId = jobId,
                        errorCode = code.ifBlank { "RETRY_SCHEDULED" },
                        nextRetryAtMs = nextRetryAtMs,
                        messageHi = msgHi.ifBlank {
                            "आपका खाता लॉक कर दिया गया है। शेष क्लाउड सफाई सर्वर द्वारा लगभग ~15 मिनट में स्वतः पूरी की जाएगी — कृपया दोबारा लॉगिन न करें।"
                        },
                        messageEn = msgEn.ifBlank {
                            "Your account has been locked. Remaining cleanup will finish automatically on the server (~15 min retry) — please do not sign back in."
                        }
                    )
                }

                code == "ADMIN_DELETION_DEFERRED" -> {
                    AccountDeletionResult.AdminDeferred(
                        messageHi = msgHi.ifBlank {
                            "प्रशासक (ADMIN) खाता हटाना व स्वामित्व हस्तांतरण चरण 1 में उपलब्ध नहीं है।"
                        },
                        messageEn = msgEn.ifBlank {
                            "Admin account deletion and ownership transfer are not available in Phase 1."
                        }
                    )
                }

                code == "REAUTH_REQUIRED" || code == "REAUTH_PROVIDER_UNSUPPORTED" -> {
                    AccountDeletionResult.ReauthRequired(
                        errorCode = code,
                        messageHi = msgHi.ifBlank {
                            "सुरक्षा के लिए कृपया अभी Google या अपने पासवर्ड से अपनी पहचान पुनः सत्यापित करें।"
                        },
                        messageEn = msgEn.ifBlank {
                            "For security, please re-authenticate freshly with Google or your password."
                        }
                    )
                }

                code == "DELETION_IN_PROGRESS" -> {
                    AccountDeletionResult.InProgress(
                        jobId = jobId,
                        messageHi = msgHi.ifBlank {
                            "इस खाते के विलोपन की प्रक्रिया पहले से चल रही है। कृपया कुछ क्षण प्रतीक्षा करें।"
                        },
                        messageEn = msgEn.ifBlank {
                            "Account deletion is already in progress for this account. Please wait a moment."
                        }
                    )
                }

                code == "DELETION_ESCALATED" || statusStr == "EXPIRED_ADMIN_ALERT" -> {
                    AccountDeletionResult.Escalated(
                        jobId = jobId,
                        messageHi = msgHi.ifBlank {
                            "आपका खाता सुरक्षा कारणों से लॉक कर दिया गया है और शेष सफाई समिति प्रशासक समीक्षा हेतु भेज दी गई है।"
                        },
                        messageEn = msgEn.ifBlank {
                            "Your account is disabled and remaining cleanup recovery has been escalated to an administrator."
                        }
                    )
                }

                httpStatus == 0 || code == "NETWORK_ERROR" -> {
                    AccountDeletionResult.Failure(
                        httpStatus = 0,
                        errorCode = "NETWORK_ERROR",
                        messageHi = msgHi.ifBlank {
                            "इंटरनेट कनेक्शन या सर्वर से संपर्क नहीं हो सका। कृपया पुनः प्रयास करें।"
                        },
                        messageEn = msgEn.ifBlank {
                            "Network connection error while contacting server. Please retry."
                        }
                    )
                }

                else -> {
                    val effectiveCode = code.ifBlank { if (httpStatus > 0) "HTTP_$httpStatus" else "UNKNOWN_ERROR" }
                    AccountDeletionResult.Failure(
                        httpStatus = httpStatus,
                        errorCode = effectiveCode,
                        messageHi = msgHi.ifBlank {
                            fallbackGeneric.ifBlank { "खाता हटाने का अनुरोध पूरा नहीं हो सका ($effectiveCode)।" }
                        },
                        messageEn = msgEn.ifBlank {
                            fallbackGeneric.ifBlank { "Account deletion request could not complete ($effectiveCode)." }
                        }
                    )
                }
            }
        }

        suspend fun fetchLiveFirebaseIdTokenForDeletion(
            auth: FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull(),
            forceRefresh: Boolean = true
        ): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val user = auth?.currentUser ?: throw IllegalStateException("No authenticated user")
                val token = user.getIdToken(forceRefresh).await().token?.trim().orEmpty()
                if (token.isBlank()) throw IllegalStateException("Empty ID token")
                token
            }
        }

        suspend fun fetchLiveAppCheckTokenForDeletion(forceRefresh: Boolean = false): Result<String> =
            withContext(Dispatchers.IO) {
                ensureAppCheckInitialized()
                fetchValidAppCheckToken(forceRefreshOnInvalid = forceRefresh)
            }
    }
}
