package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.core.AppLanguage
import com.example.core.GosalaBrand
import com.example.core.str
import com.example.ui.theme.ForestGreen

data class PrivacyPolicySection(
    val heading: String,
    val body: String
)

object PrivacyPolicyInfo {
    const val WEB_URL = "https://gen-lang-client-0821187064.web.app/privacy-policy"
    const val TERMS_OF_SERVICE_URL = "https://gen-lang-client-0821187064.web.app/terms-of-service"
    const val ACCOUNT_DELETION_URL = "https://gen-lang-client-0821187064.web.app/delete-account"
    const val COMMITTEE_NAME_HI = GosalaBrand.NAME_HI
    const val COMMITTEE_NAME_EN = GosalaBrand.NAME_EN
    const val SOCIETY_NAME_EN = GosalaBrand.SOCIETY_NAME_EN
    const val SOCIETY_REG_NUMBER = GosalaBrand.SOCIETY_REG_NUMBER
    const val SOCIETY_REG_DATE_HI = GosalaBrand.SOCIETY_REG_DATE_HI
    const val SOCIETY_REG_DATE_EN = GosalaBrand.SOCIETY_REG_DATE_EN
    const val SOCIETY_ACT_HI = GosalaBrand.SOCIETY_ACT_HI
    const val SOCIETY_ACT_EN = GosalaBrand.SOCIETY_ACT_EN
    const val SOCIETY_AUTHORITY_HI = GosalaBrand.SOCIETY_AUTHORITY_HI
    const val SOCIETY_AUTHORITY_EN = GosalaBrand.SOCIETY_AUTHORITY_EN
    const val SOCIETY_OFFICE_ADDRESS_HI = GosalaBrand.SOCIETY_OFFICE_ADDRESS_HI
    const val SOCIETY_OFFICE_ADDRESS_EN = GosalaBrand.SOCIETY_OFFICE_ADDRESS_EN
    // Existing Gaushala Registration (kept separate from Society Registration)
    const val REGISTRATION_NUMBER = GosalaBrand.GAUSHALA_REG_NUMBER
    const val REGISTRATION_DATE = GosalaBrand.GAUSHALA_REG_DATE
    const val GAUSHALA_PIN_CODE = GosalaBrand.GAUSHALA_PIN_CODE
    const val CONTACT_EMAIL = "jaybholegoshalasamiti0@gmail.com"
    const val CONTACT_PHONE = "8818846152"
    const val CONTACT_MAILTO_URI = "mailto:$CONTACT_EMAIL"
    const val CONTACT_TEL_URI = "tel:$CONTACT_PHONE"
    const val CONTACT_ADDRESS_HI = GosalaBrand.ADDRESS_HI
    const val CONTACT_ADDRESS_EN = GosalaBrand.ADDRESS_EN

    fun sectionsFor(language: AppLanguage): List<PrivacyPolicySection> {
        return if (language == AppLanguage.HINDI) hindiSections else englishSections
    }

    private val hindiSections = listOf(
        PrivacyPolicySection(
            heading = "1. परिचय और संस्था का विवरण",
            body = "यह गोपनीयता नीति $COMMITTEE_NAME_HI ($SOCIETY_NAME_EN / $COMMITTEE_NAME_EN) — सोसायटी पंजीयन क्रमांक: $SOCIETY_REG_NUMBER ($SOCIETY_REG_DATE_HI, $SOCIETY_ACT_HI) तथा पृथक पूर्व गौशाला पंजीयन क्रमांक: $REGISTRATION_NUMBER (दिनांक: $REGISTRATION_DATE, पिन कोड: $GAUSHALA_PIN_CODE) — के Android ऐप और आधिकारिक वेब पोर्टल (https://gen-lang-client-0821187064.web.app) पर लागू होती है। यह ऐप गौशाला प्रबंधन, डिजिटल गौवंश पहचान (QR कोड), पशु चिकित्सा सहायता व ऑनलाइन दान अभिलेखों के लिए उपयोग किया जाता है।"
        ),
        PrivacyPolicySection(
            heading = "2. Firebase Authentication और Google Sign-In",
            body = "ऐप में लॉगिन और भूमिका पहचान (PUBLIC, STAFF, ADMIN) के लिए Firebase Authentication का उपयोग होता है, जिसमें Google Sign-In (Android Credential Manager) तथा ईमेल/पासवर्ड साइन-इन शामिल हैं। लॉगिन करने पर आपका Firebase UID, ईमेल पता, नाम, प्रोफ़ाइल फोटो URL (यदि उपलब्ध हो), भाषा प्राथमिकता और उपयोगकर्ता भूमिका Firestore के /users/{uid} संग्रह में सहेजी जाती है।"
        ),
        PrivacyPolicySection(
            heading = "3. Cloud Firestore और Firebase Storage",
            body = "ऐप का डेटा Google Firebase प्रोजेक्ट gen-lang-client-0821187064 (Cloud Firestore और Firebase Storage) में संग्रहीत होता है। इसमें उपयोगकर्ता प्रोफ़ाइल, गौवंश रिकॉर्ड (cattle, cattlePhotos), कर्मचारी विवरण (staffAccounts, staffOperations), सूचनाएं, गौ-सेवा गोद अनुरोध (sponsorships), उत्पाद ऑर्डर तथा अपलोड की गई छवियां (cattle_photos/, payment_qr/, product_photos/, notification_photos/) शामिल हैं।"
        ),
        PrivacyPolicySection(
            heading = "4. गायों की फोटो और QR Code गोपनीयता",
            body = "प्रत्येक पंजीकृत गाय का QR कोड https://gen-lang-client-0821187064.web.app/cattle/<ANIMAL_CODE> से जुड़ा होता है। केवल एडमिन द्वारा सार्वजनिक रूप से स्वीकृत (publicApproved == true) गायों की फोटो और बुनियादी देखभाल/स्वास्थ्य जानकारी (publicCattleCards) ही QR स्कैन पर सार्वजनिक दिखती है। आंतरिक कर्मचारी नोट्स व निजी प्रशासनिक रिकॉर्ड सार्वजनिक नहीं किए जाते।"
        ),
        PrivacyPolicySection(
            heading = "5. दान और भुगतान (UPI / Razorpay / Cash)",
            body = "दान, गोद सहायता या उत्पाद अनुरोध दर्ज करते समय दानदाता का नाम (या 'गुप्त दान' विकल्प जहाँ रसीद पर नाम छिपा रहता है), मोबाइल नंबर, वैकल्पिक ईमेल/शहर, राशि, उद्देश्य, भुगतान माध्यम (UPI / RAZORPAY / CASH) तथा लेन-देन/UTR संदर्भ सहेजा जाता है। ऑनलाइन गेटवे व UPI सत्यापन सर्वर-साइड Firebase Cloud Functions द्वारा किया जाता है। ऐप आपके बैंक पासवर्ड, कार्ड नंबर, CVV या UPI PIN कभी संग्रहीत नहीं करता। केवल भुगतान सत्यापन (VERIFIED_SUCCESS) के बाद ही रसीद सक्रिय होती है।"
        ),
        PrivacyPolicySection(
            heading = "6. AI Gemini सहायक और App Check सुरक्षा",
            body = "गौ-स्वास्थ्य और संचालन संबंधी प्रश्न पूछने पर आपके द्वारा लिखे गए लक्षण/संदेश और वैकल्पिक रूप से संलग्न गाय की फोटो Firebase AI Logic (Gemini) को App Check सुरक्षा (रिलीज़ बिल्ड में Play Integrity और वेब पर reCAPTCHA Enterprise) के माध्यम से भेजी जाती हैं। अधिकृत कर्मचारी प्राप्त AI रिपोर्ट को Firestore (aiVetReports) में सहेज सकते हैं।"
        ),
        PrivacyPolicySection(
            heading = "7. माइक्रोफ़ोन (Microphone / RECORD_AUDIO)",
            body = "AI सहायक में वॉइस टाइपिंग (बोलकर प्रश्न लिखने) के लिए आपसे रनटाइम पर RECORD_AUDIO अनुमति मांगी जाती है। यह Android के SpeechRecognizer के माध्यम से आवाज़ को टेक्स्ट में बदलता है। आपकी कच्ची ऑडियो रिकॉर्डिंग Firebase सर्वर पर अपलोड या संग्रहीत नहीं की जाती है।"
        ),
        PrivacyPolicySection(
            heading = "8. कैमरा (Camera) और फोटो चयन",
            body = "QR कोड स्कैन करने (CameraX / ML Kit) तथा गाय या सूचना की फोटो खींचने के लिए रनटाइम पर CAMERA अनुमति मांगी जाती है; ली गई फोटो पहले डिवाइस के अस्थायी कैश (FileProvider) में बनती है और अपलोड चुनने पर Firebase Storage में जाती है। गैलरी से फोटो चुनने के लिए बिना अतिरिक्त अनुमति वाला Android Photo Picker (PickVisualMedia) उपयोग होता है — ऐप READ_EXTERNAL_STORAGE या READ_MEDIA_IMAGES/VIDEO अनुमति नहीं मांगता।"
        ),
        PrivacyPolicySection(
            heading = "9. सूचनाएं (Notifications) और स्थानीय डिवाइस डेटा",
            body = "टीकाकरण, जांच और गौशाला अलर्ट के लिए POST_NOTIFICATIONS (Android 13+) तथा RECEIVE_BOOT_COMPLETED / AlarmManager का उपयोग होता है। भाषा, थीम और रिमाइंडर सेटिंग्स आपके डिवाइस पर Jetpack DataStore (gosala_prefs) व SharedPreferences (gosala_reminder_store) में स्थानीय रूप से सहेजी जाती हैं।"
        ),
        PrivacyPolicySection(
            heading = "10. Google AdMob विज्ञापन",
            body = "डैशबोर्ड स्क्रीन पर बैनर विज्ञापन दिखाने के लिए Google Mobile Ads SDK (AdMob) एकीकृत है। Google AdMob विज्ञापन दिखाने व धोखाधड़ी रोकने के लिए डिवाइस Advertising ID (AD_ID), नेटवर्क स्थिति व ऐप इंटरैक्शन जानकारी का उपयोग कर सकता है। प्री-रिलीज़/टेस्टिंग बिल्ड में आधिकारिक Google Test Ad IDs उपयोग हो रहे हैं; प्रोडक्शन बिल्ड में Google की Privacy Policy के अनुसार Live Ad Units का उपयोग होगा।"
        ),
        PrivacyPolicySection(
            heading = "11. डेटा सुरक्षा और स्व-सेवा खाता विलोपन (Account Deletion)",
            body = "आपका क्लाउड डेटा Firebase प्रोजेक्ट gen-lang-client-0821187064 में Firebase Authentication, App Check और Firestore/Storage Security Rules द्वारा सुरक्षित रखा जाता है। अब PUBLIC और STAFF उपयोगकर्ता ऐप की Profile Settings → 'मेरा खाता हटाएँ' या सीधे वेबसाइट https://gen-lang-client-0821187064.web.app/delete-account पर ताज़ा Google या पासवर्ड पुनः सत्यापन (Re-authentication) के बाद स्वयं अपना खाता हटा सकते हैं।\n• क्या हटता है (तत्काल / कार्य पूर्ण होने पर): Firebase Auth खाता, /users/{uid} (लिंक किए गए Google प्रोफ़ाइल फोटो URL सहित), व्यक्तिगत सूचनाएं व UID संदर्भ, तथा STAFF के लिए आपकी अपनी staffAccounts/staffInvites पहुँच (और डिवाइस की स्थानीय सेटिंग्स/रिमाइंडर)। Firebase Storage में कोई व्यक्तिगत उपयोगकर्ता फ़ाइल/अवतार सहेजा नहीं जाता। ADMIN खाता विलोपन व स्वामित्व हस्तांतरण संस्थागत सुरक्षा के लिए चरण 1 में उपलब्ध नहीं है।\n• क्या सुरक्षित रहता है (कारण व अवधि): पुराने दान, रसीदें, भुगतान आदेश व वित्तीय/ऑडिट लॉग भारतीय लेखा, ऑडिट एवं पारदर्शिता नियमों के तहत 7–8 वित्तीय वर्षों (या लागू कानून अनुसार) तक सुरक्षित रहते हैं। गौवंश रिकॉर्ड, QR कोड, संस्थागत Firebase Storage फोटो (cattle_photos/, product_photos/, notification_photos/, payment_qr/), स्वास्थ्य/चारा लॉग व गोद/उत्पाद अभिलेख निरंतर पशु देखभाल व रिकॉर्ड अखंडता हेतु सुरक्षित रहते हैं। अस्थायी सर्वर विलोपन जॉब लॉग बिना ईमेल/फ़ोन के होते हैं और Firestore TTL द्वारा (एस्केलेटेड जॉब हेतु अधिकतम 30 दिन में) स्वतः समाप्त हो जाते हैं।"
        ),
        PrivacyPolicySection(
            heading = "12. आधिकारिक संपर्क और पंजीयन विवरण",
            body = "संस्था का नाम: $SOCIETY_NAME_EN / $COMMITTEE_NAME_EN ($COMMITTEE_NAME_HI)\n• आधिकारिक सोसायटी पंजीयन क्रमांक: $SOCIETY_REG_NUMBER\n• सोसायटी पंजीयन दिनांक: $SOCIETY_REG_DATE_HI\n• पंजीयन अधिनियम: $SOCIETY_ACT_HI\n• पंजीयन प्राधिकारी: $SOCIETY_AUTHORITY_HI\n• पंजीकृत कार्यालय पता (आधिकारिक सोसायटी प्रमाण-पत्र अनुसार): $SOCIETY_OFFICE_ADDRESS_HI\n• पूर्व गौशाला पंजीयन क्रमांक (पृथक): $REGISTRATION_NUMBER\n• पूर्व गौशाला पंजीयन दिनांक: $REGISTRATION_DATE\n• पिन कोड: $GAUSHALA_PIN_CODE\nआधिकारिक ईमेल: $CONTACT_EMAIL\nआधिकारिक मोबाइल: $CONTACT_PHONE\nवास्तविक गौशाला संचालन एवं संपर्क पता: $CONTACT_ADDRESS_HI\nवेब गोपनीयता नीति: $WEB_URL"
        )
    )

    private val englishSections = listOf(
        PrivacyPolicySection(
            heading = "1. Overview & Organization",
            body = "This Privacy Policy applies to the $SOCIETY_NAME_EN / $COMMITTEE_NAME_EN ($COMMITTEE_NAME_HI) — Society Registration No.: $SOCIETY_REG_NUMBER ($SOCIETY_REG_DATE_EN, $SOCIETY_ACT_EN) and separate existing Gaushala Registration No.: $REGISTRATION_NUMBER (Date: $REGISTRATION_DATE, PIN: $GAUSHALA_PIN_CODE) — Android application and official web portal (https://gen-lang-client-0821187064.web.app) used for goshala management, digital cattle QR profiles, veterinary AI assistance, and donation records."
        ),
        PrivacyPolicySection(
            heading = "2. Firebase Authentication & Google Sign-In",
            body = "For user sign-in and role-based access (PUBLIC, STAFF, ADMIN), the app uses Firebase Authentication including Google Sign-In (Android Credential Manager) and Email/Password authentication. Upon sign-in, your Firebase UID, email address, display name, profile photo URL (if provided), preferred language, and assigned role are stored in Cloud Firestore under /users/{uid}."
        ),
        PrivacyPolicySection(
            heading = "3. Cloud Firestore & Firebase Storage",
            body = "Application records are stored in Google Firebase project gen-lang-client-0821187064 (Cloud Firestore and Firebase Storage). This includes user profiles, cattle care and health logs (cattle, cattlePhotos), staff operations (staffAccounts, staffOperations), notifications, sponsorship/product requests, and uploaded images (cattle_photos/, payment_qr/, product_photos/, notification_photos/)."
        ),
        PrivacyPolicySection(
            heading = "4. Cattle Photos & Public QR Codes",
            body = "Each cattle QR code resolves to https://gen-lang-client-0821187064.web.app/cattle/<ANIMAL_CODE>. Only cattle records explicitly marked publicApproved == true (publicCattleCards) are publicly viewable via QR scan. Internal administrative notes, private staff data, and unapproved records remain restricted."
        ),
        PrivacyPolicySection(
            heading = "5. Donations & Payments (UPI / Razorpay / Cash)",
            body = "When recording donations, sponsorships, or product orders, the app collects donor name (or supports Anonymous Donation where name is hidden on receipts), mobile number, optional email/city, amount, purpose, payment method (UPI / RAZORPAY / CASH), and UTR/transaction reference. Online payment verification runs server-side via Firebase Cloud Functions. The app never stores bank passwords, card numbers, CVV, or UPI PINs. Receipts unlock only after verified payment status (VERIFIED_SUCCESS)."
        ),
        PrivacyPolicySection(
            heading = "6. AI Gemini Assistant & App Check",
            body = "When using the AI Veterinary & Goshala Assistant, typed symptoms/questions and optionally attached cow photos are processed via Firebase AI Logic (Gemini), protected by Firebase App Check (Play Integrity in release builds, reCAPTCHA Enterprise on web). Authorized staff may save generated advice to Firestore (aiVetReports)."
        ),
        PrivacyPolicySection(
            heading = "7. Microphone Permission (RECORD_AUDIO)",
            body = "The app requests RECORD_AUDIO runtime permission only when you use voice dictation inside the AI Assistant. Voice input is transcribed locally via Android SpeechRecognizer into text; raw audio recordings are NOT uploaded to or stored on Firebase servers."
        ),
        PrivacyPolicySection(
            heading = "8. Camera Permission & Photo Picker",
            body = "CAMERA runtime permission is requested only for QR scanning (CameraX / ML Kit barcode scanning) and taking cattle or notification photos (staged briefly in app cache via FileProvider before user-initiated upload). Gallery uploads use Android's zero-permission Photo Picker (PickVisualMedia); the app does not request broad media/storage permissions (READ_EXTERNAL_STORAGE / READ_MEDIA_IMAGES / READ_MEDIA_VIDEO)."
        ),
        PrivacyPolicySection(
            heading = "9. Notifications & Local Device Storage",
            body = "POST_NOTIFICATIONS (Android 13+) and RECEIVE_BOOT_COMPLETED / AlarmManager are used to deliver goshala reminders and alerts. Language, theme, and reminder settings are stored locally on your device in Jetpack DataStore (gosala_prefs) and SharedPreferences (gosala_reminder_store)."
        ),
        PrivacyPolicySection(
            heading = "10. Google AdMob Advertising",
            body = "Dashboard screens integrate the Google Mobile Ads SDK (AdMob) to display banner ads. AdMob may collect device Advertising ID (AD_ID), network information, and ad interaction signals governed by Google's Privacy Policy. Pre-release/testing builds use official Google Test Ad IDs (USE_LIVE_ADS = false); production builds use configured live ad units."
        ),
        PrivacyPolicySection(
            heading = "11. Data Security & Self-Service Account Deletion",
            body = "Cloud data is stored in Firebase project gen-lang-client-0821187064 protected by Firebase Authentication, App Check, and Firestore/Storage Security Rules, while UI preferences stay on your device. PUBLIC and STAFF users can permanently delete their own account directly in Profile Settings → 'Delete My Account' or standalone on the web at https://gen-lang-client-0821187064.web.app/delete-account after fresh Google or Email/Password re-authentication.\n• What is deleted (immediately / upon job completion): Your Firebase Auth account, /users/{uid} profile (including any linked Google photo URL), personal notifications & UID references, and for STAFF, your own staffAccounts/staffInvites access (plus local device DataStore and reminders). No personal user avatars or files are stored in Firebase Storage. Self-service deletion and ownership transfer for ADMIN accounts are unavailable in Phase 1 to prevent leaving the organization unmanaged.\n• What is preserved (reason & retention period): Donations, receipts, payment orders/transactions, and financial/audit logs are retained for 7–8 financial years (or as required by applicable Indian law) for statutory accounting, audit, and transparency compliance. Cattle profiles, QR codes, institutional Firebase Storage media (cattle_photos/, product_photos/, notification_photos/, payment_qr/), health/fodder logs, sponsorships, and product orders are retained for ongoing animal care and institutional record integrity. Temporary deletion job state omits raw email/phone and auto-expires via Firestore TTL (up to 30 days max for escalated jobs)."
        ),
        PrivacyPolicySection(
            heading = "12. Official Contact & Registration Details",
            body = "Organization: $SOCIETY_NAME_EN / $COMMITTEE_NAME_EN ($COMMITTEE_NAME_HI)\n• Official Society Registration No.: $SOCIETY_REG_NUMBER\n• Society Registration Date: $SOCIETY_REG_DATE_EN\n• Registered Under: $SOCIETY_ACT_EN\n• Registration Authority: $SOCIETY_AUTHORITY_EN\n• Registered Office Address (as per Society Registration Certificate): $SOCIETY_OFFICE_ADDRESS_EN\n• Existing Gaushala Registration No. (Separate): $REGISTRATION_NUMBER\n• Existing Gaushala Registration Date: $REGISTRATION_DATE\n• PIN Code: $GAUSHALA_PIN_CODE\nOfficial Email: $CONTACT_EMAIL\nOfficial Mobile: $CONTACT_PHONE\nOperational Gaushala & Contact Address: $CONTACT_ADDRESS_EN\nWeb Policy URL: $WEB_URL"
        )
    )
}

@Composable
fun PrivacyPolicyDialog(
    initialLanguage: AppLanguage,
    onDismiss: () -> Unit
) {
    var policyLang by remember(initialLanguage) { mutableStateOf(initialLanguage) }
    val uriHandler = LocalUriHandler.current
    val sections = remember(policyLang) { PrivacyPolicyInfo.sectionsFor(policyLang) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .testTag("privacy_policy_dialog"),
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PrivacyTip,
                            contentDescription = null,
                            tint = ForestGreen
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = str(policyLang, "गोपनीयता नीति", "Privacy Policy"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ForestGreen
                            )
                            Text(
                                text = str(policyLang, PrivacyPolicyInfo.COMMITTEE_NAME_HI, PrivacyPolicyInfo.COMMITTEE_NAME_EN),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = policyLang == AppLanguage.HINDI,
                            onClick = { policyLang = AppLanguage.HINDI },
                            label = { Text("हिन्दी", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("privacy_dialog_lang_hi")
                        )
                        FilterChip(
                            selected = policyLang == AppLanguage.ENGLISH,
                            onClick = { policyLang = AppLanguage.ENGLISH },
                            label = { Text("EN", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("privacy_dialog_lang_en")
                        )
                    }
                }

                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .testTag("privacy_policy_scroll"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    sections.forEachIndexed { index, section ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = section.heading,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = ForestGreen
                                )
                                Text(
                                    text = section.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (index == sections.lastIndex) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .clickable {
                                                runCatching { uriHandler.openUri(PrivacyPolicyInfo.CONTACT_MAILTO_URI) }
                                            }
                                            .padding(vertical = 4.dp)
                                            .testTag("privacy_contact_email_link"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Email,
                                            contentDescription = str(policyLang, "ईमेल भेजें", "Send Email"),
                                            tint = ForestGreen,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = PrivacyPolicyInfo.CONTACT_EMAIL,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ForestGreen,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .clickable {
                                                runCatching { uriHandler.openUri(PrivacyPolicyInfo.CONTACT_TEL_URI) }
                                            }
                                            .padding(vertical = 4.dp)
                                            .testTag("privacy_contact_phone_link"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Phone,
                                            contentDescription = str(policyLang, "कॉल करें", "Call Mobile"),
                                            tint = ForestGreen,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = PrivacyPolicyInfo.CONTACT_PHONE,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ForestGreen,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(PrivacyPolicyInfo.TERMS_OF_SERVICE_URL) } },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("privacy_terms_link")
                    ) {
                        Text(
                            text = str(policyLang, "सेवा की शर्तें", "Terms of Service"),
                            style = MaterialTheme.typography.labelSmall,
                            color = ForestGreen,
                            textDecoration = TextDecoration.Underline
                        )
                    }
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(PrivacyPolicyInfo.ACCOUNT_DELETION_URL) } },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("privacy_delete_account_link")
                    ) {
                        Text(
                            text = str(policyLang, "खाता हटाएँ", "Account Deletion"),
                            style = MaterialTheme.typography.labelSmall,
                            color = ForestGreen,
                            textDecoration = TextDecoration.Underline
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { runCatching { uriHandler.openUri(PrivacyPolicyInfo.WEB_URL) } },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("privacy_open_web_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = str(policyLang, "वेब पर खोलें", "Open Web"),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("privacy_dialog_close_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = str(policyLang, "बंद करें", "Close"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
