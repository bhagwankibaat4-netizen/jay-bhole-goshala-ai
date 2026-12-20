package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import com.example.core.AppLanguage
import com.example.core.AppThemeMode
import com.example.core.GosalaBrand
import com.example.data.model.LoginPortal
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.ui.auth.AuthScreen
import com.example.ui.components.SamitiRulesContent
import com.example.ui.components.SamitiRulesDialog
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
class SamitiRulesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun samitiRulesContent_hasAll17RulesAndSeparateOfficialRegistrations() {
        assertEquals(17, SamitiRulesContent.rules.size)
        assertEquals((1..17).toList(), SamitiRulesContent.rules.map { it.number })

        val fullRulesText = SamitiRulesContent.rules.joinToString("\n") { rule ->
            "${rule.title}\n${rule.summary}\n${rule.points.joinToString("\n")}"
        }

        val expectedTitleFragments = listOf(
            "1. समिति का उद्देश्य और गौसेवा का महत्व",
            "2. गौमाता और अन्य गौवंश की सुरक्षा एवं देखभाल",
            "3. प्रतिदिन पर्याप्त चारा, स्वच्छ पानी और उचित आवास की व्यवस्था",
            "4. बीमार, घायल और कमजोर पशुओं का पशु चिकित्सक से उपचार",
            "5. नए पशुओं के लिए स्वास्थ्य जांच और अलग रखने की व्यवस्था",
            "6. गौशाला की साफ-सफाई, गोबर प्रबंधन और स्वच्छता",
            "7. अध्यक्ष, उपाध्यक्ष, सचिव, कोषाध्यक्ष और समिति के सदस्यों के कर्तव्य",
            "8. समिति की बैठक, निर्णय और कार्यवाही का रिकॉर्ड",
            "9. दान, चंदा और आर्थिक लेन-देन में पारदर्शिता",
            "10. आय-व्यय का रिकॉर्ड और नियमानुसार ऑडिट",
            "11. कर्मचारियों, सेवकों और स्वयंसेवकों के कर्तव्य",
            "12. गौशाला में आने वाले आगंतुकों के नियम",
            "13. गौवंश के हस्तांतरण और संरक्षण संबंधी नियम",
            "14. पशुओं के साथ क्रूरता, मारपीट, भूखा-प्यासा रखने और लापरवाही पर रोक",
            "15. शिकायत निवारण और अनुशासन व्यवस्था",
            "16. आपातकालीन चिकित्सा और सुरक्षा व्यवस्था",
            "17. पशु क्रूरता निवारण अधिनियम, पशु कल्याण संबंधी लागू नियमों और अन्य लागू सरकारी कानूनों का पालन"
        )
        expectedTitleFragments.forEach { title ->
            assertTrue("Missing Samiti rule title: $title", fullRulesText.contains(title))
        }

        // Official Society Registration (Hindi)
        assertEquals(5, SamitiRulesContent.registrationFields.size)
        assertEquals(
            listOf(
                "पंजीयन क्रमांक",
                "पंजीयन दिनांक",
                "पंजीयन अधिनियम",
                "पंजीयन प्राधिकारी",
                "पंजीकृत कार्यालय पता"
            ),
            SamitiRulesContent.registrationFields.map { it.label }
        )
        assertEquals(
            listOf(
                "02/44/01/28749/26",
                "16/12/2026",
                GosalaBrand.SOCIETY_ACT_HI,
                GosalaBrand.SOCIETY_AUTHORITY_HI,
                GosalaBrand.SOCIETY_OFFICE_ADDRESS_HI
            ),
            SamitiRulesContent.registrationFields.map { it.value }
        )

        // Official Society Registration (English)
        assertEquals(5, SamitiRulesContent.registrationFieldsEn.size)
        assertEquals(
            listOf(
                "Registration No.",
                "Registration Date",
                "Registered Under",
                "Registration Authority",
                "Registered Office Address"
            ),
            SamitiRulesContent.registrationFieldsEn.map { it.label }
        )
        assertEquals(
            listOf(
                "02/44/01/28749/26",
                "16/12/2026",
                GosalaBrand.SOCIETY_ACT_EN,
                GosalaBrand.SOCIETY_AUTHORITY_EN,
                GosalaBrand.SOCIETY_OFFICE_ADDRESS_EN
            ),
            SamitiRulesContent.registrationFieldsEn.map { it.value }
        )

        val allSocietyValues = (SamitiRulesContent.registrationFields + SamitiRulesContent.registrationFieldsEn)
            .joinToString("\n") { it.value }
        assertFalse(allSocietyValues.contains("[यहाँ बाद में भरेंगे]"))
        assertFalse(allSocietyValues.contains("2404"))
        assertFalse(Regex("\\b(PAN|80G|12A)\\b").containsMatchIn(allSocietyValues))

        // Existing Gaushala Registration preserved strictly separately
        assertEquals(3, SamitiRulesContent.gaushalaRegistrationFields.size)
        assertEquals(
            listOf("2404", "21/04/2022", "476115"),
            SamitiRulesContent.gaushalaRegistrationFields.map { it.value }
        )
        assertEquals(3, SamitiRulesContent.gaushalaRegistrationFieldsEn.size)
        assertEquals(
            listOf("2404", "21/04/2022", "476115"),
            SamitiRulesContent.gaushalaRegistrationFieldsEn.map { it.value }
        )
        assertFalse(GosalaBrand.SOCIETY_REG_NUMBER == GosalaBrand.GAUSHALA_REG_NUMBER)
    }

    @Test
    fun profileSettingsScreen_opensSamitiRulesPageNextToAboutAndPrivacyPolicy() {
        composeRule.setContent {
            GosalaTheme {
                ProfileSettingsScreen(
                    language = AppLanguage.HINDI,
                    themeMode = AppThemeMode.SYSTEM,
                    session = UserSession(
                        uid = "user_hi_1",
                        email = "sevak@example.com",
                        displayName = "गौ सेवक",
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

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_registration_card"))
        composeRule.onNodeWithTag("profile_registration_card").assertIsDisplayed()

        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_privacy_policy_button"))
        composeRule.onNodeWithTag("profile_privacy_policy_button").assertIsDisplayed()

        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_samiti_rules_button"))
        composeRule.onNodeWithTag("profile_samiti_rules_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("samiti_rules_topbar_title").assertIsDisplayed()

        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_registration_details")
        composeRule.onNodeWithTag("samiti_registration_section").assertIsDisplayed()
        composeRule.onNodeWithTag("samiti_registration_card").assertIsDisplayed()
        val inDialogCard = hasAnyAncestor(hasTestTag("samiti_registration_card"))
        composeRule.onNode(hasText("सोसायटी एवं गौशाला पंजीयन विवरण") and inDialogCard).assertIsDisplayed()
        composeRule.onNode(hasText("02/44/01/28749/26") and inDialogCard).assertIsDisplayed()
        composeRule.onNode(hasText("16/12/2026") and inDialogCard).assertIsDisplayed()
        composeRule.onNode(hasText("पंजीयन क्रमांक:") and inDialogCard).assertIsDisplayed()
        composeRule.onNode(hasText("पंजीकृत कार्यालय पता:") and inDialogCard).assertIsDisplayed()
        composeRule.onNode(hasText("2404") and inDialogCard).performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasText("21/04/2022") and inDialogCard).performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasText("476115") and inDialogCard).performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasText(GosalaBrand.ADDRESS_HI) and inDialogCard).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_rule_1")
        composeRule.onNodeWithTag("samiti_rule_card_1").assertIsDisplayed()

        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_rule_17")
        composeRule.onNodeWithTag("samiti_rule_card_17").assertIsDisplayed()

        composeRule.onNodeWithTag("samiti_rules_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_dialog").assertDoesNotExist()
    }

    @Test
    fun englishMode_rendersOfficialSocietyAndGaushalaDetailsInDialogAndProfile() {
        composeRule.setContent {
            GosalaTheme {
                SamitiRulesDialog(
                    language = AppLanguage.ENGLISH,
                    onDismiss = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_registration_details")
        composeRule.onNodeWithText("Society & Gaushala Registration").assertIsDisplayed()
        composeRule.onNodeWithText("02/44/01/28749/26").assertIsDisplayed()
        composeRule.onNodeWithText("16/12/2026").assertIsDisplayed()
        composeRule.onNodeWithText("Registrar of Societies, Madhya Pradesh").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2404").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("476115").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(GosalaBrand.ADDRESS_EN).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun englishMode_profileSettingsDisplaysOfficialRegistrationCard() {
        composeRule.setContent {
            GosalaTheme {
                ProfileSettingsScreen(
                    language = AppLanguage.ENGLISH,
                    themeMode = AppThemeMode.SYSTEM,
                    session = UserSession(
                        uid = "user_en_1",
                        email = "sevak@example.com",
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

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_registration_card"))
        composeRule.onNodeWithTag("profile_registration_card").assertIsDisplayed()
        composeRule.onNodeWithText("Society & Gaushala Registration").assertIsDisplayed()
        composeRule.onNodeWithText("Registrar of Societies, Madhya Pradesh").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2404").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("476115").performScrollTo().assertIsDisplayed()
        val inProfileCard = hasAnyAncestor(hasTestTag("profile_registration_card"))
        composeRule.onNode(hasText(GosalaBrand.ADDRESS_EN) and inProfileCard).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun authScreen_opensSamitiRulesPageNextToPrivacyPolicyAndDismissesFromFooter() {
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

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_samiti_rules_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_dialog").assertIsDisplayed()

        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_rules_footer")
        composeRule.onNodeWithTag("samiti_rules_footer_back_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_dialog").assertDoesNotExist()
    }

    @Test
    fun samitiRules_darkThemeRendersRoleRightsAndRegisteredBylawsVerificationNote() {
        val allPoints = SamitiRulesContent.rules.joinToString("\n") { "${it.title}\n${it.points.joinToString("\n")}" }
        assertTrue(allPoints.contains("अध्यक्ष के अधिकार व जिम्मेदारियाँ"))
        assertTrue(allPoints.contains("सचिव के अधिकार व जिम्मेदारियाँ"))
        assertTrue(allPoints.contains("समिति सदस्यों के अधिकार व जिम्मेदारियाँ"))

        composeRule.setContent {
            GosalaTheme(darkTheme = true) {
                ProfileSettingsScreen(
                    language = AppLanguage.HINDI,
                    themeMode = AppThemeMode.DARK,
                    session = UserSession(
                        uid = "user_hi_dark",
                        email = "sevak@example.com",
                        displayName = "गौ सेवक",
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

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_settings_list")
            .performScrollToNode(hasTestTag("profile_samiti_rules_button"))
        composeRule.onNodeWithTag("profile_samiti_rules_button").performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("samiti_rules_list")
            .performScrollToKey("samiti_rules_footer")
        composeRule.onNodeWithText("पंजीकृत उपनियमों", substring = true).assertIsDisplayed()
    }
}
