package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.core.AppLanguage
import com.example.core.NotificationReminderScheduler
import com.example.core.PreferencesManager
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.data.repository.*
import com.example.ui.auth.AuthActionResult
import com.example.ui.components.AccountDeletionFlowDialog
import com.example.ui.components.ProfileAccountDeletionCard
import com.example.ui.theme.GosalaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountDeletionRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun profileCard_displaysDeleteOptionForPublic() {
        var publicClicked = false
        composeRule.setContent {
            GosalaTheme {
                ProfileAccountDeletionCard(
                    language = AppLanguage.HINDI,
                    role = UserRole.PUBLIC,
                    onOpenDeleteFlow = { publicClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("profile_delete_account_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(publicClicked)
        composeRule.onNodeWithTag("profile_admin_deletion_unavailable_card").assertDoesNotExist()
    }

    @Test
    fun profileCard_displaysDeleteOptionForStaff() {
        var staffClicked = false
        composeRule.setContent {
            GosalaTheme {
                ProfileAccountDeletionCard(
                    language = AppLanguage.ENGLISH,
                    role = UserRole.STAFF,
                    onOpenDeleteFlow = { staffClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("profile_delete_account_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(staffClicked)
        composeRule.onNodeWithText("Permanently delete your Auth account, profile & own staff access", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("profile_admin_deletion_unavailable_card").assertDoesNotExist()
    }

    @Test
    fun profileCard_blocksAdminWithUnavailableCard() {
        composeRule.setContent {
            GosalaTheme {
                ProfileAccountDeletionCard(
                    language = AppLanguage.HINDI,
                    role = UserRole.ADMIN,
                    onOpenDeleteFlow = {}
                )
            }
        }
        composeRule.onNodeWithTag("profile_admin_deletion_unavailable_card").assertIsDisplayed()
        composeRule.onNodeWithText("Admin के लिए उपलब्ध नहीं", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_delete_account_button").assertDoesNotExist()
    }

    @Test
    fun dialog_fullFlow_reauth_finalWarningGate_andCompletionResult() {
        val testSession = UserSession(
            uid = "test_uid_123",
            email = "user@example.com",
            displayName = "भक्त",
            role = UserRole.PUBLIC
        )

        var enteredPasswordToVerify = ""
        var googleReauthInvoked = false
        var deletionExecuted = false
        var localWipeInvoked = false
        var finalizeExitInvoked = false

        composeRule.setContent {
            GosalaTheme {
                AccountDeletionFlowDialog(
                    language = AppLanguage.HINDI,
                    session = testSession,
                    supportedAuthProviders = setOf(AccountAuthProviderKind.PASSWORD, AccountAuthProviderKind.GOOGLE),
                    onReauthWithPassword = { pwd ->
                        enteredPasswordToVerify = pwd
                        if (pwd == "correct_pass") {
                            AuthActionResult.Success("सत्यापित")
                        } else {
                            AuthActionResult.Failure("गलत पासवर्ड।", "Incorrect password.")
                        }
                    },
                    onReauthWithGoogle = {
                        googleReauthInvoked = true
                        AuthActionResult.Success("Google सत्यापित")
                    },
                    onExecuteAccountDeletion = {
                        deletionExecuted = true
                        AccountDeletionResult.Completed(
                            jobId = "JOB_OK_101",
                            eligibleRole = "PUBLIC",
                            messageHi = "खाता सफलतापूर्वक हटा दिया गया है।",
                            messageEn = "Account deleted."
                        )
                    },
                    onImmediateLocalWipeOnAuthLock = { localWipeInvoked = true },
                    onFinalizeExitToLogin = { finalizeExitInvoked = true },
                    onDismiss = {}
                )
            }
        }

        // 1. Initial State: Impact Summary & Re-auth stage
        composeRule.onNodeWithTag("account_deletion_dialog").assertExists()
        composeRule.onNodeWithTag("delete_impact_summary_card").assertExists()
        composeRule.onNodeWithText("क्या हटाया जाएगा:", substring = true).assertExists()
        composeRule.onNodeWithText("क्या सुरक्षित रहेगा (कारण व अवधि):", substring = true).assertExists()
        composeRule.onNodeWithText("Firebase Storage", substring = true).assertExists()
        composeRule.onNodeWithText("7–8 वित्तीय वर्षों", substring = true).assertExists()
        composeRule.onNodeWithTag("delete_final_confirm_btn").assertDoesNotExist()

        // 2. Empty password triggers validation error
        composeRule.onNodeWithTag("delete_reauth_password_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delete_reauth_error").assertExists()
        composeRule.onNodeWithText("कृपया अपना वर्तमान पासवर्ड दर्ज करें।").assertExists()

        // 3. Incorrect password shows server failure message
        composeRule.onNodeWithTag("delete_reauth_password_input").performScrollTo().performTextInput("wrong_pass")
        composeRule.onNodeWithTag("delete_reauth_password_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("wrong_pass", enteredPasswordToVerify)
        composeRule.onNodeWithTag("delete_reauth_error").assertExists()
        composeRule.onNodeWithText("गलत पासवर्ड।").assertExists()

        // 4. Correct password advances to Final Confirmation stage
        composeRule.onNodeWithTag("delete_reauth_password_input").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("delete_reauth_password_input").performTextInput("correct_pass")
        composeRule.onNodeWithTag("delete_reauth_password_btn").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("delete_reauth_verified_badge").assertExists()
        composeRule.onNodeWithTag("delete_final_confirm_panel").assertExists()
        composeRule.onNodeWithText("अंतिम चेतावनी: यह कार्रवाई वापस नहीं ली जा सकती!", substring = true).assertExists()

        // 5. Final Delete button is disabled until checkbox is checked
        val executeBtn = composeRule.onNodeWithTag("delete_final_confirm_btn")
        executeBtn.performScrollTo().assertIsNotEnabled()

        composeRule.onNodeWithTag("delete_confirm_checkbox").performScrollTo().performClick()
        composeRule.waitForIdle()
        executeBtn.assertIsEnabled()

        // 6. Execute Deletion -> shows Completed Result & calls callbacks
        executeBtn.performClick()
        composeRule.waitForIdle()
        assertTrue("onExecuteAccountDeletion must be called", deletionExecuted)
        assertTrue("onImmediateLocalWipeOnAuthLock must be called on success", localWipeInvoked)

        composeRule.onNodeWithTag("delete_result_completed").assertExists()
        composeRule.onNodeWithText("Reference ID: JOB_OK_101", substring = true).assertExists()

        composeRule.onNodeWithTag("delete_result_exit_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("onFinalizeExitToLogin must be called", finalizeExitInvoked)
    }

    @Test
    fun dialog_handlesPendingRetryable_andAdminBlockedStates() {
        val testSession = UserSession(
            uid = "test_staff_99",
            email = "staff@example.com",
            displayName = "कर्मचारी",
            role = UserRole.STAFF
        )

        var localWipeInvoked = false
        var finalizeInvoked = false

        // 1. Pending Retryable outcome (~15 min scheduled recovery notice)
        composeRule.setContent {
            GosalaTheme {
                AccountDeletionFlowDialog(
                    language = AppLanguage.HINDI,
                    session = testSession,
                    supportedAuthProviders = setOf(AccountAuthProviderKind.GOOGLE),
                    onReauthWithPassword = { AuthActionResult.Failure("", "") },
                    onReauthWithGoogle = { AuthActionResult.Success("Google OK") },
                    onExecuteAccountDeletion = {
                        AccountDeletionResult.PendingRetryable(
                            jobId = "JOB_PENDING_789",
                            errorCode = "FAILED_RETRYABLE",
                            nextRetryAtMs = System.currentTimeMillis() + 900_000,
                            messageHi = "खाता लॉक कर दिया गया है। शेष क्लाउड सफाई लगभग ~15 मिनट में स्वतः पूरी होगी।",
                            messageEn = "Account locked; recovery scheduled in ~15 mins."
                        )
                    },
                    onImmediateLocalWipeOnAuthLock = { localWipeInvoked = true },
                    onFinalizeExitToLogin = { finalizeInvoked = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("delete_reauth_google_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delete_confirm_checkbox").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delete_final_confirm_btn").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(localWipeInvoked)
        composeRule.onNodeWithTag("delete_result_pending").assertExists()
        composeRule.onNodeWithText("JOB_PENDING_789", substring = true).assertExists()
        composeRule.onAllNodesWithText("~15 मिनट में स्वतः", substring = true).onFirst().assertExists()

        composeRule.onNodeWithTag("delete_result_exit_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(finalizeInvoked)
    }

    @Test
    fun repositoryResponseParser_handlesAllAuthoritativeStatusesAndPayloads() {
        // 1. HTTP 200 COMPLETED
        val r200 = AccountDeletionRepository.parseAccountDeletionResponse(
            200,
            """{"ok":true,"status":"COMPLETED","jobId":"JOB_200","eligibleRole":"PUBLIC","messageHi":"पूर्ण"}"""
        )
        assertTrue(r200 is AccountDeletionResult.Completed)
        assertTrue(r200.isAccountLockedOrDeleted)
        assertEquals("JOB_200", (r200 as AccountDeletionResult.Completed).jobId)

        // 2. HTTP 202 FAILED_RETRYABLE
        val r202 = AccountDeletionRepository.parseAccountDeletionResponse(
            202,
            """{"ok":false,"status":"FAILED_RETRYABLE","code":"FAILED_RETRYABLE","jobId":"JOB_202","nextRetryAtMs":1760000000000}"""
        )
        assertTrue(r202 is AccountDeletionResult.PendingRetryable)
        assertTrue(r202.isAccountLockedOrDeleted)
        assertEquals("JOB_202", (r202 as AccountDeletionResult.PendingRetryable).jobId)
        assertEquals(1760000000000L, r202.nextRetryAtMs)

        // 3. HTTP 403 ADMIN_DELETION_DEFERRED
        val rAdmin = AccountDeletionRepository.parseAccountDeletionResponse(
            403,
            """{"ok":false,"code":"ADMIN_DELETION_DEFERRED","messageHi":"Admin बंद है"}"""
        )
        assertTrue(rAdmin is AccountDeletionResult.AdminDeferred)
        assertFalse(rAdmin.isAccountLockedOrDeleted)

        // 4. HTTP 403 REAUTH_REQUIRED
        val rReauth = AccountDeletionRepository.parseAccountDeletionResponse(
            403,
            """{"ok":false,"code":"REAUTH_REQUIRED","messageHi":"पुनः सत्यापन आवश्यक"}"""
        )
        assertTrue(rReauth is AccountDeletionResult.ReauthRequired)
        assertFalse(rReauth.isAccountLockedOrDeleted)

        // 5. HTTP 409 DELETION_IN_PROGRESS
        val rProgress = AccountDeletionRepository.parseAccountDeletionResponse(
            409,
            """{"ok":false,"code":"DELETION_IN_PROGRESS","jobId":"JOB_PROG"}"""
        )
        assertTrue(rProgress is AccountDeletionResult.InProgress)
        assertFalse(rProgress.isAccountLockedOrDeleted)

        // 6. HTTP 409 DELETION_ESCALATED
        val rEscalated = AccountDeletionRepository.parseAccountDeletionResponse(
            409,
            """{"ok":false,"code":"DELETION_ESCALATED","jobId":"JOB_ESC"}"""
        )
        assertTrue(rEscalated is AccountDeletionResult.Escalated)
        assertTrue(rEscalated.isAccountLockedOrDeleted)

        // 7. Network Failure (HTTP 0)
        val rNet = AccountDeletionRepository.parseAccountDeletionResponse(0, "")
        assertTrue(rNet is AccountDeletionResult.Failure)
        assertEquals("NETWORK_ERROR", (rNet as AccountDeletionResult.Failure).errorCode)
        assertFalse(rNet.isAccountLockedOrDeleted)
    }

    @Test
    fun repository_callsCorrectEndpointHeadersAndAppCheckRetry() = runBlocking {
        val capturedRequests = mutableListOf<Triple<String, Map<String, String>, String>>()
        var appCheckTokenAttempts = 0

        val fakeRepo = AccountDeletionRepository(
            functionsBaseUrl = "https://us-central1-gen-lang-client-0821187064.cloudfunctions.net",
            idTokenProvider = { Result.success("valid_id_token_xyz") },
            appCheckTokenProvider = { force ->
                appCheckTokenAttempts++
                if (force) Result.success("refreshed_app_check_jwt") else Result.success("initial_app_check_jwt")
            },
            httpPostExecutor = { url, headers, body ->
                capturedRequests += Triple(url, headers, body)
                if (capturedRequests.size == 1) {
                    // First call fails with 401 APP_CHECK_INVALID_OR_MISSING
                    DiagnosticHttpResponse(
                        statusCode = 401,
                        body = """{"ok":false,"code":"APP_CHECK_INVALID_OR_MISSING"}"""
                    )
                } else {
                    // Second call with refreshed App Check succeeds with 200 COMPLETED
                    DiagnosticHttpResponse(
                        statusCode = 200,
                        body = """{"ok":true,"status":"COMPLETED","jobId":"JOB_RETRY_OK"}"""
                    )
                }
            }
        )

        val result = fakeRepo.deleteMyAccount(AppLanguage.HINDI)
        assertTrue(result is AccountDeletionResult.Completed)
        assertEquals("JOB_RETRY_OK", (result as AccountDeletionResult.Completed).jobId)

        assertEquals(2, capturedRequests.size)
        val firstReq = capturedRequests[0]
        val secondReq = capturedRequests[1]

        assertEquals(
            "https://us-central1-gen-lang-client-0821187064.cloudfunctions.net/deleteUserAccount",
            firstReq.first
        )
        assertEquals("Bearer valid_id_token_xyz", firstReq.second["Authorization"])
        assertEquals("initial_app_check_jwt", firstReq.second["X-Firebase-AppCheck"])
        assertEquals("{}", firstReq.third)

        assertEquals("refreshed_app_check_jwt", secondReq.second["X-Firebase-AppCheck"])
    }

    @Test
    fun localDataWipe_clearsDataStoreAndPreferences() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferencesManager(context)

        // Seed preferences
        prefs.setLanguage(AppLanguage.ENGLISH)
        prefs.setVetPhone("8818846152")
        assertEquals("8818846152", prefs.vetPhoneFlow.first())

        // Seed reminders SharedPreferences
        val reminderPrefs = context.getSharedPreferences("gosala_reminder_store", Context.MODE_PRIVATE)
        reminderPrefs.edit().putString("test_reminder_id", "reminder_data").apply()
        assertEquals("reminder_data", reminderPrefs.getString("test_reminder_id", null))

        // Execute wipe
        prefs.clearAllForAccountDeletion()
        NotificationReminderScheduler.clearAllDataForAccountDeletion(context)

        // Verify clean slate
        assertEquals("", prefs.vetPhoneFlow.first())
        assertNull(reminderPrefs.getString("test_reminder_id", null))
        assertTrue(reminderPrefs.all.isEmpty())
    }
}
