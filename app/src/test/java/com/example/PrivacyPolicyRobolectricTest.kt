package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.core.AppLanguage
import com.example.core.AppThemeMode
import com.example.data.model.LoginPortal
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.ui.auth.AuthScreen
import com.example.ui.components.PrivacyPolicyInfo
import com.example.ui.screens.ProfileSettingsScreen
import com.example.ui.theme.GosalaTheme
import com.example.ui.viewmodel.DataUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrivacyPolicyRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun privacyPolicySections_coverOfficialDetailsAndZeroPlaceholdersInHindiAndEnglish() {
        val hiText = PrivacyPolicyInfo.sectionsFor(AppLanguage.HINDI)
            .joinToString("\n") { "${it.heading}\n${it.body}" }
        val enText = PrivacyPolicyInfo.sectionsFor(AppLanguage.ENGLISH)
            .joinToString("\n") { "${it.heading}\n${it.body}" }

        for (required in listOf(
            "Firebase Authentication",
            "Google Sign-In",
            "Cloud Firestore",
            "Firebase Storage",
            "QR",
            "UPI",
            "Razorpay",
            "Gemini",
            "RECORD_AUDIO",
            "CAMERA",
            "AdMob",
            "AD_ID",
            "Jay Bhole Gosala Samiti",
            "Jay Bhole Goshala Samiti",
            "जय भोले गौशाला समिति",
            "02/44/01/28749/26",
            "2404",
            "21/04/2022",
            "476115",
            "jaybholegoshalasamiti0@gmail.com",
            "8818846152",
            PrivacyPolicyInfo.WEB_URL
        )) {
            assertTrue("Hindi privacy policy missing: $required", hiText.contains(required))
            assertTrue("English privacy policy missing: $required", enText.contains(required))
        }

        assertEquals(
            "ग्राम मेहदोरा, तहसील पोरसा, विकासखंड पोरसा, जिला मुरैना, मध्य प्रदेश – 476115.",
            PrivacyPolicyInfo.CONTACT_ADDRESS_HI
        )
        assertEquals(
            "Village Mehdora, Tehsil Porsa, Block Porsa, District Morena, Madhya Pradesh – 476115.",
            PrivacyPolicyInfo.CONTACT_ADDRESS_EN
        )
        assertTrue(hiText.contains(PrivacyPolicyInfo.CONTACT_ADDRESS_HI))
        assertTrue(enText.contains(PrivacyPolicyInfo.CONTACT_ADDRESS_EN))

        assertTrue(hiText.contains("16/12/2026"))
        assertTrue(hiText.contains(PrivacyPolicyInfo.SOCIETY_ACT_HI))
        assertTrue(hiText.contains(PrivacyPolicyInfo.SOCIETY_AUTHORITY_HI))
        assertTrue(hiText.contains(PrivacyPolicyInfo.SOCIETY_OFFICE_ADDRESS_HI))

        assertTrue(enText.contains("16/12/2026"))
        assertTrue(enText.contains(PrivacyPolicyInfo.SOCIETY_ACT_EN))
        assertTrue(enText.contains(PrivacyPolicyInfo.SOCIETY_AUTHORITY_EN))
        assertTrue(enText.contains(PrivacyPolicyInfo.SOCIETY_OFFICE_ADDRESS_EN))

        for (unverifiedClaim in listOf("PAN", "80G", "12A")) {
            assertFalse("Hindi policy must not invent $unverifiedClaim", Regex("\\b$unverifiedClaim\\b").containsMatchIn(hiText))
            assertFalse("English policy must not invent $unverifiedClaim", Regex("\\b$unverifiedClaim\\b").containsMatchIn(enText))
        }

        for (placeholder in listOf(
            "[OFFICIAL_CONTACT_EMAIL]",
            "[OFFICIAL_CONTACT_PHONE]",
            "[OFFICIAL_CONTACT_ADDRESS]"
        )) {
            assertFalse("Hindi policy must not contain placeholder $placeholder", hiText.contains(placeholder))
            assertFalse("English policy must not contain placeholder $placeholder", enText.contains(placeholder))
        }

        assertTrue("Hindi policy must mention delete-account URL", hiText.contains("/delete-account"))
        assertTrue("English policy must mention delete-account URL", enText.contains("/delete-account"))
        assertTrue("Hindi policy must disclose 7-8 financial year retention", hiText.contains("7–8 वित्तीय वर्षों"))
        assertTrue("English policy must disclose 7-8 financial year retention", enText.contains("7–8 financial years"))
        assertTrue("Hindi policy must disclose 30-day TTL", hiText.contains("30 दिन"))
        assertTrue("English policy must disclose 30-day TTL", enText.contains("30 days"))
        assertTrue("Hindi policy must specify PUBLIC & STAFF roles", hiText.contains("PUBLIC") && hiText.contains("STAFF"))
        assertTrue("English policy must specify PUBLIC & STAFF roles", enText.contains("PUBLIC") && enText.contains("STAFF"))
        assertFalse("Hindi policy must not claim delete button is missing", hiText.contains("बटन उपलब्ध नहीं है"))
        assertFalse("English policy must not claim deletion is not implemented", enText.contains("not yet implemented"))
    }

    @Test
    fun authScreen_displaysPrivacyPolicyLinkAndOpensBilingualDialog() {
        composeRule.setContent {
            GosalaTheme {
                AuthScreen(
                    language = AppLanguage.HINDI,
                    onToggleLanguage = {},
                    selectedPortal = LoginPortal.PUBLIC,
                    onSelectPortal = {},
                    sessionError = null,
                    rejectedAccountNote = null,
                    skipAutoSignIn = true,
                    isResolvingSession = false,
                    onAuthSuccess = {}
                )
            }
        }

        composeRule.onNodeWithTag("auth_privacy_policy_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("privacy_policy_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("1. परिचय और संस्था का विवरण").assertIsDisplayed()

        // Switch to English inside Privacy Policy dialog
        composeRule.onNodeWithTag("privacy_dialog_lang_en").performClick()
        composeRule.onNodeWithText("1. Overview & Organization").assertIsDisplayed()

        composeRule.onNodeWithTag("privacy_dialog_close_button").performClick()
        composeRule.onNodeWithTag("privacy_policy_dialog").assertDoesNotExist()
    }

    @Test
    fun profileSettingsScreen_opensPrivacyDialogWithClickableMailtoAndTelLinks() {
        val openedUris = mutableListOf<String>()
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUris += uri
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                GosalaTheme {
                    ProfileSettingsScreen(
                        language = AppLanguage.ENGLISH,
                        themeMode = AppThemeMode.SYSTEM,
                        session = UserSession(
                            uid = "user_1",
                            email = "bhakt@example.com",
                            displayName = "Gau Sevak",
                            role = UserRole.PUBLIC
                        ),
                        auditLogsState = DataUiState.Success(emptyList()),
                        onSetLanguage = {},
                        onSetThemeMode = {},
                        onOpenReports = {},
                        onSignOut = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_privacy_policy_button"))
        composeRule.onNodeWithTag("profile_privacy_policy_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("privacy_policy_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("1. Overview & Organization").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_open_web_button").assertIsDisplayed()

        composeRule.onNodeWithText("12. Official Contact & Registration Details")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("privacy_contact_email_link")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("privacy_contact_phone_link")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        assertEquals(
            listOf("mailto:jaybholegoshalasamiti0@gmail.com", "tel:8818846152"),
            openedUris
        )
        assertTrue(
            composeRule.onAllNodesWithText(PrivacyPolicyInfo.WEB_URL, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )

        composeRule.onNodeWithTag("privacy_dialog_close_button").performClick()
        composeRule.onNodeWithTag("privacy_policy_dialog").assertDoesNotExist()
    }
}
