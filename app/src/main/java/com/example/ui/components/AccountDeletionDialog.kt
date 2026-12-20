package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.AppLanguage
import com.example.core.str
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.data.repository.AccountAuthProviderKind
import com.example.data.repository.AccountDeletionResult
import com.example.ui.auth.AuthActionResult
import com.example.ui.theme.AlertRed
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.Saffron
import kotlinx.coroutines.launch

private enum class AccountDeletionUiStage {
    REAUTH,
    FINAL_CONFIRM,
    DELETING,
    RESULT
}

@Composable
fun ProfileAccountDeletionCard(
    language: AppLanguage,
    role: UserRole,
    onOpenDeleteFlow: () -> Unit
) {
    if (role == UserRole.ADMIN) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profile_admin_deletion_unavailable_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.AdminPanelSettings,
                    contentDescription = str(language, "प्रशासक खाता सुरक्षा", "Admin Account Protection"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = str(
                            language,
                            "मेरा खाता हटाएँ (Admin के लिए उपलब्ध नहीं)",
                            "Delete My Account (Unavailable for Admin)"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = str(
                            language,
                            "सुरक्षा कारणों से प्रशासक (ADMIN) खाता हटाना और स्वामित्व हस्तांतरण (Ownership Transfer) चरण 1 में उपलब्ध नहीं है। केवल PUBLIC और STAFF उपयोगकर्ता ही अपना खाता हटा सकते हैं।",
                            "ADMIN account deletion and ownership transfer are not available in Phase 1 for institutional safety. Self-service deletion is enabled for PUBLIC and STAFF accounts only."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        return
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AlertRed.copy(alpha = 0.08f)),
        border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onOpenDeleteFlow)
            .testTag("profile_delete_account_button")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.DeleteForever,
                contentDescription = str(language, "मेरा खाता हटाएँ", "Delete My Account"),
                tint = AlertRed
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = str(language, "मेरा खाता हटाएँ", "Delete My Account"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AlertRed
                )
                Text(
                    text = if (role == UserRole.STAFF) {
                        str(
                            language,
                            "Auth खाता, प्रोफ़ाइल व आपकी staff पहुँच स्थायी रूप से हटाएँ (दान, गौवंश व QR सुरक्षित रहेंगे)",
                            "Permanently delete your Auth account, profile & own staff access (donations, cattle & QR stay intact)"
                        )
                    } else {
                        str(
                            language,
                            "Firebase Auth व व्यक्तिगत प्रोफ़ाइल स्थायी रूप से हटाएँ (दान, रसीदें व गौ-रिकॉर्ड सुरक्षित रहेंगे)",
                            "Permanently delete your Auth account & profile (donations, receipts & cattle stay preserved)"
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = AlertRed
            )
        }
    }
}

@Composable
fun AccountDeletionFlowDialog(
    language: AppLanguage,
    session: UserSession,
    supportedAuthProviders: Set<AccountAuthProviderKind>,
    onReauthWithPassword: suspend (String) -> AuthActionResult,
    onReauthWithGoogle: suspend () -> AuthActionResult,
    onExecuteAccountDeletion: suspend () -> AccountDeletionResult,
    onImmediateLocalWipeOnAuthLock: suspend (AccountDeletionResult) -> Unit,
    onFinalizeExitToLogin: (AccountDeletionResult) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(AccountDeletionUiStage.REAUTH) }
    var reauthBusy by remember { mutableStateOf(false) }
    var reauthError by remember { mutableStateOf<String?>(null) }
    var currentPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmChecked by remember { mutableStateOf(false) }
    var deletionResult by remember { mutableStateOf<AccountDeletionResult?>(null) }

    val lockedOutcome = deletionResult?.isAccountLockedOrDeleted == true
    val allowDismiss = stage != AccountDeletionUiStage.DELETING && !lockedOutcome

    fun startDeletionExecution() {
        if (stage == AccountDeletionUiStage.DELETING) return
        stage = AccountDeletionUiStage.DELETING
        scope.launch {
            val res = runCatching { onExecuteAccountDeletion() }.getOrElse { err ->
                AccountDeletionResult.Failure(
                    httpStatus = 0,
                    errorCode = "CLIENT_EXCEPTION",
                    messageHi = "खाता हटाने की प्रक्रिया में त्रुटि आई। कृपया पुनः प्रयास करें।",
                    messageEn = err.localizedMessage ?: "An unexpected error occurred while deleting account."
                )
            }
            when (res) {
                is AccountDeletionResult.ReauthRequired -> {
                    deletionResult = null
                    reauthError = str(language, res.messageHi, res.messageEn)
                    confirmChecked = false
                    stage = AccountDeletionUiStage.REAUTH
                }
                else -> {
                    if (res.isAccountLockedOrDeleted) {
                        runCatching { onImmediateLocalWipeOnAuthLock(res) }
                    }
                    deletionResult = res
                    stage = AccountDeletionUiStage.RESULT
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (allowDismiss) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = allowDismiss,
            dismissOnClickOutside = allowDismiss
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 660.dp)
                .testTag("account_deletion_dialog"),
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = if (lockedOutcome) Saffron else AlertRed
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = str(language, "सुरक्षित खाता विलोपन", "Secure Account Deletion"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (lockedOutcome) Saffron else AlertRed
                        )
                        Text(
                            text = session.email.ifBlank { session.displayName },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider()

                when (stage) {
                    AccountDeletionUiStage.REAUTH -> {
                        // Impact disclosure card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("delete_impact_summary_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = str(language, "क्या हटाया जाएगा:", "What will be deleted:"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = AlertRed
                                )
                                val staffExtraHi = if (session.role == UserRole.STAFF) " तथा आपकी अपनी staffAccounts/staffInvites पहुँच" else ""
                                val staffExtraEn = if (session.role == UserRole.STAFF) " and your own staffAccounts/staffInvites access" else ""
                                Text(
                                    text = str(
                                        language,
                                        "• आपका Firebase Authentication खाता (लॉगिन हमेशा के लिए बंद होगा)\n• आपकी व्यक्तिगत प्रोफ़ाइल (/users/{uid}, नाम/ईमेल/लिंक की गई प्रोफ़ाइल फोटो URL) व व्यक्तिगत सूचनाएं$staffExtraHi\n• डिवाइस पर सहेजी गई स्थानीय प्राथमिकताएं व रिमाइंडर\n• Firebase Storage: कोई व्यक्तिगत उपयोगकर्ता फ़ाइल/अवतार सहेजा नहीं जाता; सर्वर विलोपन जॉब लॉग बिना ईमेल/फ़ोन के होते हैं (एस्केलेटेड जॉब अधिकतम 30 दिन में स्वतः समाप्त)।",
                                        "• Your Firebase Authentication account (permanently removed)\n• Your personal profile (/users/{uid}, incl. name/email/linked photo URL) and personal notifications$staffExtraEn\n• Local app settings and scheduled reminders on this device\n• Firebase Storage: no personal user files/avatars are stored; temporary server job logs contain no raw email/phone (auto-expire within 30 days max)."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )

                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = str(language, "क्या सुरक्षित रहेगा (कारण व अवधि):", "What stays preserved (reason & retention):"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = ForestGreen
                                )
                                Text(
                                    text = str(
                                        language,
                                        "• वित्तीय व लेखा अभिलेख (दान, रसीदें, भुगतान आदेश, ऑडिट लॉग): भारतीय लेखा, ऑडिट एवं पारदर्शिता नियमों के तहत 7–8 वित्तीय वर्षों (या लागू कानून अनुसार) तक सुरक्षित।\n• संस्थागत गौशाला अभिलेख (गौवंश प्रोफ़ाइल, QR कोड, स्वास्थ्य/चारा लॉग, संस्थागत Storage फोटो: cattle_photos/, product_photos/, notification_photos/, payment_qr/): निरंतर पशु देखभाल व रिकॉर्ड अखंडता हेतु सुरक्षित।",
                                        "• Financial & audit records (donations, receipts, payments, audit logs): retained 7–8 financial years (or as required by applicable Indian law) for accounting, audit, and transparency compliance.\n• Institutional goshala records (cattle profiles, QR codes, health/fodder logs, Admin-managed Storage folders: cattle_photos/, product_photos/, notification_photos/, payment_qr/): retained for ongoing animal care and record integrity."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Text(
                            text = str(
                                language,
                                "चरण 1: आगे बढ़ने से पहले अपनी पहचान पुनः सत्यापित करें:",
                                "Step 1: Re-authenticate to confirm your identity:"
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (!reauthError.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("delete_reauth_error")
                            ) {
                                Text(
                                    text = reauthError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (supportedAuthProviders.isEmpty()) {
                            Text(
                                text = str(
                                    language,
                                    "इस खाते के लिए Google या पासवर्ड पुनः सत्यापन उपलब्ध नहीं है। कृपया समिति से संपर्क करें।",
                                    "Neither Google nor Email/Password verification is linked to this account. Please contact the committee."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = AlertRed
                            )
                        } else {
                            if (AccountAuthProviderKind.PASSWORD in supportedAuthProviders) {
                                OutlinedTextField(
                                    value = currentPassword,
                                    onValueChange = {
                                        currentPassword = it
                                        reauthError = null
                                    },
                                    enabled = !reauthBusy,
                                    label = {
                                        Text(str(language, "वर्तमान पासवर्ड दर्ज करें", "Enter Current Password"))
                                    },
                                    singleLine = true,
                                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { passwordVisible = !passwordVisible },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = str(language, "पासवर्ड दिखाएँ/छिपाएँ", "Toggle password visibility")
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_reauth_password_input")
                                )

                                Button(
                                    onClick = {
                                        if (reauthBusy) return@Button
                                        if (currentPassword.isBlank()) {
                                            reauthError = str(
                                                language,
                                                "कृपया अपना वर्तमान पासवर्ड दर्ज करें।",
                                                "Please enter your current password."
                                            )
                                            return@Button
                                        }
                                        reauthError = null
                                        reauthBusy = true
                                        scope.launch {
                                            val authRes = runCatching { onReauthWithPassword(currentPassword) }.getOrElse {
                                                AuthActionResult.Failure(
                                                    messageHi = "पासवर्ड सत्यापन में त्रुटि हुई।",
                                                    messageEn = "Password verification failed."
                                                )
                                            }
                                            reauthBusy = false
                                            when (authRes) {
                                                is AuthActionResult.Success -> {
                                                    currentPassword = ""
                                                    confirmChecked = false
                                                    stage = AccountDeletionUiStage.FINAL_CONFIRM
                                                }
                                                is AuthActionResult.Failure -> {
                                                    reauthError = str(language, authRes.messageHi, authRes.messageEn)
                                                }
                                            }
                                        }
                                    },
                                    enabled = !reauthBusy,
                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_reauth_password_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (reauthBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        str(language, "पासवर्ड से सत्यापित करें", "Verify Current Password"),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            if (AccountAuthProviderKind.GOOGLE in supportedAuthProviders) {
                                OutlinedButton(
                                    onClick = {
                                        if (reauthBusy) return@OutlinedButton
                                        reauthError = null
                                        reauthBusy = true
                                        scope.launch {
                                            val authRes = runCatching { onReauthWithGoogle() }.getOrElse {
                                                AuthActionResult.Failure(
                                                    messageHi = "Google पुनः सत्यापन में त्रुटि हुई।",
                                                    messageEn = "Google re-authentication failed."
                                                )
                                            }
                                            reauthBusy = false
                                            when (authRes) {
                                                is AuthActionResult.Success -> {
                                                    confirmChecked = false
                                                    stage = AccountDeletionUiStage.FINAL_CONFIRM
                                                }
                                                is AuthActionResult.Failure -> {
                                                    reauthError = str(language, authRes.messageHi, authRes.messageEn)
                                                }
                                            }
                                        }
                                    },
                                    enabled = !reauthBusy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_reauth_google_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        str(language, "Google से पुनः सत्यापन करें", "Re-authenticate with Google"),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        TextButton(
                            onClick = onDismiss,
                            enabled = !reauthBusy,
                            modifier = Modifier
                                .align(Alignment.End)
                                .minimumInteractiveComponentSize()
                                .testTag("delete_cancel_btn")
                        ) {
                            Text(str(language, "रद्द करें", "Cancel"))
                        }
                    }

                    AccountDeletionUiStage.FINAL_CONFIRM -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ForestGreen.copy(alpha = 0.12f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("delete_reauth_verified_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = str(language, "पहचान पुनः सत्यापित हो गई ✓", "Identity freshly verified ✓"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ForestGreen,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = AlertRed.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("delete_final_confirm_panel")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = str(
                                        language,
                                        "अंतिम चेतावनी: यह कार्रवाई वापस नहीं ली जा सकती!",
                                        "Final Warning: This Action Cannot Be Undone!"
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = AlertRed
                                )
                                Text(
                                    text = str(
                                        language,
                                        "पुष्टि करने पर आपका Firebase खाता और व्यक्तिगत प्रोफ़ाइल स्थायी रूप से हटा दिए जाएंगे और आप इस सत्र से साइन आउट हो जाएंगे। पुराने दान, रसीदें, भुगतान व गौवंश रिकॉर्ड गौशाला लेखा पारदर्शिता के लिए सुरक्षित रखे जाएंगे।",
                                        "Upon confirmation, your Firebase login and personal profile will be permanently deleted and your session will end immediately. Historical donations, receipts, payments, and cattle records remain preserved."
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable { confirmChecked = !confirmChecked }
                                .testTag("delete_confirm_checkbox")
                        ) {
                            Checkbox(
                                checked = confirmChecked,
                                onCheckedChange = { confirmChecked = it }
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = str(
                                    language,
                                    "मैं समझता/समझती हूँ कि मेरा खाता स्थायी रूप से हट जाएगा।",
                                    "I understand my account will be permanently deleted."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Button(
                            onClick = { startDeletionExecution() },
                            enabled = confirmChecked,
                            colors = ButtonDefaults.buttonColors(containerColor = AlertRed),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("delete_final_confirm_btn"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = str(language, "हाँ, मेरा खाता स्थायी रूप से हटाएँ", "Yes, Permanently Delete Account"),
                                fontWeight = FontWeight.Bold
                            )
                        }

                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .align(Alignment.End)
                                .minimumInteractiveComponentSize()
                                .testTag("delete_cancel_btn")
                        ) {
                            Text(str(language, "रद्द करें", "Cancel"))
                        }
                    }

                    AccountDeletionUiStage.DELETING -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp)
                                .testTag("delete_loading_indicator"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = AlertRed)
                            Text(
                                text = str(
                                    language,
                                    "आपका खाता और व्यक्तिगत डेटा सुरक्षित रूप से हटाया जा रहा है...",
                                    "Securely deleting your account and personal records..."
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    AccountDeletionUiStage.RESULT -> {
                        val res = deletionResult
                        when (res) {
                            is AccountDeletionResult.Completed -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = ForestGreen.copy(alpha = 0.12f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_completed")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(language, "खाता सफलतापूर्वक हटा दिया गया", "Account Permanently Deleted"),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = ForestGreen
                                        )
                                        Text(
                                            text = str(language, res.messageHi, res.messageEn),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (res.jobId.isNotBlank()) {
                                            Text(
                                                text = "Reference ID: ${res.jobId}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = { onFinalizeExitToLogin(res) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_result_exit_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(str(language, "लॉगिन स्क्रीन पर जाएँ", "Return to Login"), fontWeight = FontWeight.Bold)
                                }
                            }

                            is AccountDeletionResult.PendingRetryable -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Saffron.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Saffron.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_pending")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(
                                                language,
                                                "खाता लॉक कर दिया गया — सफाई सर्वर पर जारी",
                                                "Account Locked — Server Cleanup Pending"
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Saffron
                                        )
                                        Text(
                                            text = str(language, res.messageHi, res.messageEn),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            text = str(
                                                language,
                                                "कृपया दोबारा लॉगिन करने का प्रयास न करें। सर्वर लगभग ~15 मिनट में स्वतः शेष सफाई पूरी कर लेगा।",
                                                "Please do not try signing back in. Server recovery automatically retries approximately every ~15 minutes."
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (res.jobId.isNotBlank()) {
                                            Text(
                                                text = "Reference ID: ${res.jobId}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = { onFinalizeExitToLogin(res) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Saffron),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_result_exit_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(str(language, "साइन आउट करें व बाहर निकलें", "Sign Out & Exit"), fontWeight = FontWeight.Bold)
                                }
                            }

                            is AccountDeletionResult.Escalated -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Saffron.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Saffron.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_escalated")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(
                                                language,
                                                "खाता बंद — प्रशासक समीक्षा हेतु भेजा गया",
                                                "Account Disabled — Escalated to Admin"
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Saffron
                                        )
                                        Text(
                                            text = str(language, res.messageHi, res.messageEn),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (res.jobId.isNotBlank()) {
                                            Text(
                                                text = "Reference ID: ${res.jobId}",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = { onFinalizeExitToLogin(res) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Saffron),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_result_exit_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(str(language, "साइन आउट करें व बाहर निकलें", "Sign Out & Exit"), fontWeight = FontWeight.Bold)
                                }
                            }

                            is AccountDeletionResult.AdminDeferred -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_admin_blocked")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(
                                                language,
                                                "Admin खाता विलोपन अभी अनुपलब्ध है",
                                                "Admin Deletion Not Available"
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = str(language, res.messageHi, res.messageEn),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                                Button(
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_result_close_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(str(language, "बंद करें", "Close"))
                                }
                            }

                            is AccountDeletionResult.InProgress -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_in_progress")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(language, res.messageHi, res.messageEn),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (res.jobId.isNotBlank()) {
                                            Text("Reference ID: ${res.jobId}", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                Button(
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_result_close_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(str(language, "बंद करें", "Close"))
                                }
                            }

                            else -> {
                                val fail = res as? AccountDeletionResult.Failure
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delete_result_error")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = str(
                                                language,
                                                "खाता हटाने में समस्या आई",
                                                "Could Not Delete Account"
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = fail?.let { str(language, it.messageHi, it.messageEn) }
                                                ?: str(language, "कृपया पुनः प्रयास करें।", "Please try again."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onDismiss,
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("delete_result_close_btn"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(str(language, "बंद करें", "Close"))
                                    }
                                    Button(
                                        onClick = { startDeletionExecution() },
                                        colors = ButtonDefaults.buttonColors(containerColor = AlertRed),
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("delete_result_retry_btn"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(str(language, "पुनः प्रयास", "Retry"))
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
