package com.example.ui.auth

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.core.AppLanguage
import com.example.core.GosalaBrand
import com.example.core.findHostActivity
import com.example.core.str
import com.example.data.model.LoginPortal
import com.example.ui.components.GosalaAsyncResourceImage
import com.example.ui.components.GosalaOfficialLogo
import com.example.ui.components.PrivacyPolicyDialog
import com.example.ui.components.PrivacyPolicyInfo
import com.example.ui.components.SamitiRulesContent
import com.example.ui.components.SamitiRulesDialog
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.Golden
import com.example.ui.theme.Saffron
import com.example.ui.theme.SoftGoldTint
import com.google.android.gms.common.api.ApiException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "Auth"

@Composable
fun AuthScreen(
    language: AppLanguage,
    onToggleLanguage: () -> Unit,
    selectedPortal: LoginPortal,
    onSelectPortal: (LoginPortal) -> Unit,
    sessionError: String?,
    rejectedAccountNote: String?,
    skipAutoSignIn: Boolean,
    isResolvingSession: Boolean,
    onAuthSuccess: () -> Unit,
    onAuthAttemptStart: (LoginPortal?) -> Unit = {},
    emailAuthGateway: EmailAuthGateway? = null,
    externalSuccessBanner: String? = null,
    sharedCredentialManager: CredentialManager? = null,
    googleSignInDispatcher: ((Context, CredentialManager, CoroutineScope, () -> Unit, (String) -> Unit, () -> Unit) -> Unit)? = null
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val hostActivity = remember(context) { context.findHostActivity() }
    val composeScope = rememberCoroutineScope()
    val executionScope = remember(hostActivity, composeScope) {
        (hostActivity as? ComponentActivity)?.lifecycleScope ?: composeScope
    }
    val credentialManager = remember(hostActivity, context, sharedCredentialManager) {
        sharedCredentialManager ?: CredentialManager.create(hostActivity ?: context)
    }

    var isGoogleLoading by remember { mutableStateOf(false) }
    var isEmailBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var showGoogleRetry by remember { mutableStateOf(false) }
    var successBanner by remember { mutableStateOf<String?>(null) }
    var showPrivacyPolicy by remember { mutableStateOf(false) }
    var showSamitiRules by remember { mutableStateOf(false) }
    var hasAttemptedAutoSignIn by remember { mutableStateOf(false) }
    val googleSignInLock = remember { AtomicBoolean(false) }
    val autoSignInLock = remember { AtomicBoolean(false) }
    var autoSignInJob by remember { mutableStateOf<Job?>(null) }
    val onAuthSuccessLatest by rememberUpdatedState(onAuthSuccess)
    val onAuthAttemptStartLatest by rememberUpdatedState(onAuthAttemptStart)

    val isAnyBusy = isGoogleLoading || isEmailBusy || isResolvingSession

    DisposableEffect(Unit) {
        onDispose {
            autoSignInJob?.cancel()
            autoSignInJob = null
            autoSignInLock.set(false)
        }
    }

    fun triggerGoogleSignIn() {
        if (isAnyBusy || !googleSignInLock.compareAndSet(false, true)) {
            Log.d(TAG, "Ignored duplicate Google Sign-In tap while another request is active")
            return
        }
        // Detach any running auto sign-in job so onGoogleSignInClicked cleanly cancels & awaits it before launching manual picker
        val inFlightAutoJob = autoSignInJob
        autoSignInJob = null
        autoSignInLock.set(false)
        hasAttemptedAutoSignIn = true

        authError = null
        showGoogleRetry = false
        successBanner = null
        isGoogleLoading = true
        onAuthAttemptStartLatest(selectedPortal)
        val handleSuccess: () -> Unit = {
            googleSignInLock.set(false)
            isGoogleLoading = false
            showGoogleRetry = false
            onAuthSuccessLatest()
        }
        val handleError: (String) -> Unit = { msg ->
            googleSignInLock.set(false)
            isGoogleLoading = false
            showGoogleRetry = true
            onAuthAttemptStartLatest(null)
            authError = msg
        }
        val handleCancelledWithMessage: (String) -> Unit = { msg ->
            googleSignInLock.set(false)
            isGoogleLoading = false
            showGoogleRetry = true
            onAuthAttemptStartLatest(null)
            authError = msg
        }
        val handleCancelled: () -> Unit = {
            handleCancelledWithMessage(
                str(
                    language,
                    "Google साइन-इन रद्द कर दिया गया [GetCredentialCancellationException] (Stage: ACCOUNT_CHOOSER)। कृपया पुनः प्रयास करें।",
                    "Google Sign-In was cancelled [GetCredentialCancellationException] (Stage: ACCOUNT_CHOOSER). Please tap Retry to try again."
                )
            )
        }
        if (googleSignInDispatcher != null) {
            inFlightAutoJob?.cancel()
            googleSignInDispatcher(
                context,
                credentialManager,
                composeScope,
                handleSuccess,
                handleError,
                handleCancelled
            )
        } else {
            onGoogleSignInClicked(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = handleSuccess,
                onAuthError = handleError,
                scope = executionScope,
                onAuthCancelled = handleCancelled,
                language = language,
                onAuthCancelledWithMessage = handleCancelledWithMessage,
                priorAutoSignInJob = inFlightAutoJob
            )
        }
    }

    LaunchedEffect(skipAutoSignIn, selectedPortal, sessionError) {
        if (!skipAutoSignIn &&
            !hasAttemptedAutoSignIn &&
            selectedPortal == LoginPortal.PUBLIC &&
            sessionError.isNullOrBlank() &&
            authError.isNullOrBlank() &&
            !showGoogleRetry &&
            !isGoogleLoading &&
            !isEmailBusy &&
            !isResolvingSession &&
            !googleSignInLock.get() &&
            !autoSignInLock.get()
        ) {
            delay(550)
            if (!hasAttemptedAutoSignIn &&
                authError.isNullOrBlank() &&
                !showGoogleRetry &&
                !isGoogleLoading &&
                !isEmailBusy &&
                !isResolvingSession &&
                !googleSignInLock.get() &&
                !autoSignInLock.get()
            ) {
                hasAttemptedAutoSignIn = true
                autoSignInJob = attemptAutoSignIn(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = onAuthSuccessLatest,
                    onUnauthenticated = {},
                    scope = composeScope,
                    activeManualLock = googleSignInLock,
                    autoSignInLock = autoSignInLock
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Language Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(
                    onClick = onToggleLanguage,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("auth_language_toggle")
                ) {
                    Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (language == AppLanguage.HINDI) "English" else "हिंदी")
                }
            }

            Spacer(Modifier.height(8.dp))

            // Devotional Hero Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(215.dp)) {
                    GosalaAsyncResourceImage(
                        resId = R.drawable.img_hero_goshala,
                        contentDescription = str(language, GosalaBrand.NAME_HI, GosalaBrand.NAME_EN),
                        contentScale = ContentScale.Crop,
                        placeholderColor = ForestGreen,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        ForestGreen.copy(alpha = 0.45f),
                                        ForestGreen.copy(alpha = 0.92f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GosalaOfficialLogo(
                                size = 60.dp,
                                innerPadding = 2.dp,
                                borderWidth = 2.dp,
                                testTag = "auth_official_logo"
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = str(language, GosalaBrand.NAME_HI, GosalaBrand.NAME_EN),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = str(language, GosalaBrand.SUPPORTING_SLOGAN_HI, GosalaBrand.SUPPORTING_SLOGAN_EN),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Golden
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = str(language, GosalaBrand.MAIN_SLOGAN_HI_1, "Grace of Mahadev, Service to Gaumata"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = str(language, GosalaBrand.MAIN_SLOGAN_HI_2, GosalaBrand.MAIN_SLOGAN_EN),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = str(language, GosalaBrand.ADDRESS_HI, GosalaBrand.ADDRESS_EN),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(16.dp))

            // 3-Role Login Portal Selector (Intent only — server verifies role from Firestore)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = str(language, "प्रवेश पोर्टल चुनें (केवल 3 भूमिकाएँ)", "Select Login Portal (3 Roles Only)"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            Triple(LoginPortal.PUBLIC, str(language, "सार्वजनिक", "Public"), Icons.Default.VolunteerActivism),
                            Triple(LoginPortal.STAFF, str(language, "कर्मचारी", "Staff"), Icons.Default.Badge),
                            Triple(LoginPortal.ADMIN, str(language, "प्रशासक", "Admin"), Icons.Default.AdminPanelSettings)
                        ).forEach { (portal, label, icon) ->
                            val selected = selectedPortal == portal
                            val containerColor = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                            val contentColor = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val borderColor = if (selected) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = containerColor,
                                contentColor = contentColor,
                                border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .selectable(
                                        selected = selected,
                                        role = Role.Tab,
                                        onClick = {
                                            authError = null
                                            onSelectPortal(portal)
                                        }
                                    )
                                    .testTag("portal_chip_${portal.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    when (selectedPortal) {
                        LoginPortal.ADMIN -> RoleInfoRow(
                            icon = Icons.Default.AdminPanelSettings,
                            tint = ForestGreen,
                            title = str(language, "प्रशासक लॉगिन (Admin Verification)", "Admin Login (Verified UID Required)"),
                            desc = str(
                                language,
                                "केवल Firebase द्वारा सत्यापित अधिकृत Admin खाता ही प्रशासक डैशबोर्ड खोल सकता है।",
                                "Only a Firebase-authorized Admin account may access the Admin Dashboard."
                            )
                        )
                        LoginPortal.STAFF -> RoleInfoRow(
                            icon = Icons.Default.Badge,
                            tint = Saffron,
                            title = str(language, "कर्मचारी लॉगिन (Staff Access)", "Staff Login (Admin-Authorized)"),
                            desc = str(
                                language,
                                "केवल प्रशासक द्वारा स्वीकृत कर्मचारी खाते ही अपने निर्धारित मॉड्यूल देख सकते हैं।",
                                "Only admin-invited staff accounts can access assigned goshala modules."
                            )
                        )
                        LoginPortal.PUBLIC -> RoleInfoRow(
                            icon = Icons.Default.VolunteerActivism,
                            tint = MaterialTheme.colorScheme.secondary,
                            title = str(language, "सार्वजनिक उपयोगकर्ता (Public User)", "Public User"),
                            desc = str(
                                language,
                                "गौशाला दर्शन, दान रसीद एवं गौ-गोद (प्रायोजन) आवेदन हेतु साइन इन करें।",
                                "Sign in to view approved cattle, donate, and apply for cow sponsorship."
                            )
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            val displayedSuccessBanner = successBanner ?: externalSuccessBanner
            if (!displayedSuccessBanner.isNullOrBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 540.dp)
                        .testTag("auth_success_card"),
                    colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.14f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ForestGreen)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = displayedSuccessBanner,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            val displayedError = authError ?: sessionError
            if (!displayedError.isNullOrBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 540.dp)
                        .testTag("auth_error_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = displayedError,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        if (!rejectedAccountNote.isNullOrBlank()) {
                            Text(
                                text = rejectedAccountNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                            )
                        }
                        val needsEmailVerification = displayedError.contains("सत्यापन", ignoreCase = true) ||
                            displayedError.contains("verification", ignoreCase = true)
                        if (showGoogleRetry || sessionError != null || (needsEmailVerification && emailAuthGateway != null)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                            ) {
                                if (needsEmailVerification && emailAuthGateway != null) {
                                    OutlinedButton(
                                        onClick = {
                                            if (isAnyBusy) return@OutlinedButton
                                            isEmailBusy = true
                                            composeScope.launch {
                                                val result = try {
                                                    emailAuthGateway.resendEmailVerification()
                                                } finally {
                                                    isEmailBusy = false
                                                }
                                                when (result) {
                                                    is AuthActionResult.Success -> {
                                                        successBanner = str(
                                                            language,
                                                            result.messageHi ?: "सत्यापन ईमेल भेज दिया गया है।",
                                                            result.messageEn ?: "Verification email sent."
                                                        )
                                                    }
                                                    is AuthActionResult.Failure -> {
                                                        authError = str(language, result.messageHi, result.messageEn)
                                                    }
                                                }
                                            }
                                        },
                                        enabled = !isAnyBusy,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("auth_resend_verification_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MarkEmailRead,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = str(language, "सत्यापन ईमेल भेजें", "Resend Verification"),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (showGoogleRetry || sessionError != null) {
                                    OutlinedButton(
                                        onClick = { triggerGoogleSignIn() },
                                        enabled = !isAnyBusy,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("auth_retry_google_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = str(language, "पुनः प्रयास करें (Retry)", "Retry Google Login"),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // Email & Password Login / Signup / Forgot Password Card
            EmailAuthCard(
                language = language,
                selectedPortal = selectedPortal,
                isExternalBusy = isGoogleLoading || isResolvingSession,
                emailAuthGateway = emailAuthGateway,
                onAuthAttemptStart = onAuthAttemptStart,
                onAuthSuccess = onAuthSuccess,
                onAuthError = { err -> authError = err },
                onSuccessBanner = { msg -> successBanner = msg },
                onBusyChange = { busy -> isEmailBusy = busy }
            )

            Spacer(Modifier.height(14.dp))

            // Divider between Email/Password and Google Sign-In
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f))
                Text(
                    text = str(language, "  या  ", "  OR  "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
                HorizontalDivider(modifier = Modifier.weight(1f))
            }

            Spacer(Modifier.height(14.dp))

            val buttonLabel = when (selectedPortal) {
                LoginPortal.ADMIN -> str(language, "Admin Google खाते से साइन इन करें", "Sign in as Admin with Google")
                LoginPortal.STAFF -> str(language, "Staff Google खाते से साइन इन करें", "Sign in as Staff with Google")
                LoginPortal.PUBLIC -> str(language, "Google से साइन इन करें", "Sign in with Google")
            }

            Button(
                onClick = { triggerGoogleSignIn() },
                enabled = !isAnyBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
                    .height(54.dp)
                    .testTag("google_sign_in_button"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedPortal == LoginPortal.ADMIN) ForestGreen else MaterialTheme.colorScheme.primary
                )
            ) {
                if (isGoogleLoading || isResolvingSession) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(str(language, "सत्यापन हो रहा है...", "Verifying account..."))
                } else {
                    Icon(
                        imageVector = if (selectedPortal == LoginPortal.ADMIN) Icons.Default.AdminPanelSettings else Icons.AutoMirrored.Filled.Login,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = buttonLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            OutlinedButton(
                onClick = { showPrivacyPolicy = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("auth_privacy_policy_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PrivacyTip,
                    contentDescription = null,
                    tint = ForestGreen,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = str(
                        language,
                        "गोपनीयता नीति (Privacy Policy) व डेटा उपयोग देखें",
                        "View Privacy Policy & Data Usage"
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = ForestGreen,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = { showSamitiRules = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("auth_samiti_rules_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Gavel,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = SamitiRulesContent.PAGE_TITLE,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { runCatching { uriHandler.openUri(PrivacyPolicyInfo.TERMS_OF_SERVICE_URL) } },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("auth_terms_link")
                ) {
                    Text(
                        text = str(language, "सेवा की शर्तें", "Terms of Service"),
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestGreen,
                        textDecoration = TextDecoration.Underline
                    )
                }
                TextButton(
                    onClick = { runCatching { uriHandler.openUri(PrivacyPolicyInfo.ACCOUNT_DELETION_URL) } },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("auth_delete_account_link")
                ) {
                    Text(
                        text = str(language, "खाता हटाएँ", "Delete Account"),
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestGreen,
                        textDecoration = TextDecoration.Underline
                    )
                }
            }
            Text(
                text = PrivacyPolicyInfo.WEB_URL,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showPrivacyPolicy) {
        PrivacyPolicyDialog(
            initialLanguage = language,
            onDismiss = { showPrivacyPolicy = false }
        )
    }

    if (showSamitiRules) {
        SamitiRulesDialog(
            language = language,
            onDismiss = { showSamitiRules = false }
        )
    }
}

@Composable
private fun RoleInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    desc: String
) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = tint.copy(alpha = 0.14f),
            modifier = Modifier.size(34.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Safely resolves `default_web_client_id` generated by the Google Services plugin from
 * `app/google-services.json` without a hard compile-time `R.string.default_web_client_id`
 * reference, so builds never fail with `Unresolved reference: default_web_client_id` when
 * `google-services.json` is not yet restored in a local checkout.
 */
internal fun resolveDefaultWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier(
        "default_web_client_id",
        "string",
        context.packageName
    )
    if (resId == 0) return null
    return runCatching { context.getString(resId).trim() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
}

internal const val GOOGLE_CREDENTIAL_PICKER_TIMEOUT_MS = 120_000L
internal const val GOOGLE_FIREBASE_SIGNIN_TIMEOUT_MS = 25_000L
internal const val GOOGLE_AUTO_SIGNIN_TIMEOUT_MS = 12_000L

internal fun isValidGoogleIdTokenJwt(token: String): Boolean {
    val trimmed = token.trim()
    return trimmed.isNotBlank() && trimmed.count { it == '.' } == 2
}

internal data class GoogleCancellationOutcome(
    val isConfigurationOrSystemFailure: Boolean,
    val userMessage: String,
    val diagnosticCode: String? = null
)

private val NUMERIC_STATUS_CODE_REGEX = Regex("""(?:\[|status\s*code[:=\s]+|code[:=\s]+|\b)(\d{1,5})(?:\]|:|\b)""", RegexOption.IGNORE_CASE)
private val EMAIL_PII_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
private val JWT_TOKEN_REGEX = Regex("""eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+(?:\.[A-Za-z0-9_\-]+)?""")

internal fun sanitizeErrorDetailForDisplay(raw: String?): String? {
    val cleaned = raw
        ?.replace(JWT_TOKEN_REGEX, "[redacted-token]")
        ?.replace(EMAIL_PII_REGEX, "[redacted-email]")
        ?.replace('\n', ' ')
        ?.replace('\r', ' ')
        ?.replace(Regex("""\s+"""), " ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: return null
    return if (cleaned.length > 110) cleaned.take(107) + "..." else cleaned
}

internal fun gmsStatusCodeLabel(statusCode: Int): String = when (statusCode) {
    7 -> "7 (NETWORK_ERROR)"
    8 -> "8 (INTERNAL_ERROR)"
    10 -> "10 (DEVELOPER_ERROR)"
    16 -> "16 (CANCELED)"
    17 -> "17 (API_NOT_CONNECTED)"
    12500 -> "12500 (SIGN_IN_FAILED)"
    12501 -> "12501 (SIGN_IN_CANCELLED)"
    28444 -> "28444 (DEVELOPER_ERROR)"
    else -> statusCode.toString()
}

internal fun extractApiStatusCode(exception: Throwable): Int? {
    val apiEx = generateSequence(exception) { it.cause }
        .filterIsInstance<ApiException>()
        .firstOrNull()
    if (apiEx != null) return apiEx.statusCode

    val text = generateSequence(exception) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
    val lower = text.lowercase()
    if (lower.contains("sign_in_failed")) return 12500
    if (lower.contains("sign_in_cancelled")) return 12501
    if (lower.contains("developer_error")) return 10

    val candidates = NUMERIC_STATUS_CODE_REGEX.findAll(text)
        .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
        .toList()
    return candidates.firstOrNull {
        it in setOf(1, 2, 3, 7, 8, 9, 10, 16, 17, 18, 12500, 12501, 28444)
    } ?: candidates.firstOrNull()
}

internal fun extractSafeCredentialDiagnosticCode(exception: Throwable): String? {
    val leafClass = exception.javaClass.simpleName.takeIf { it.isNotBlank() } ?: "Exception"
    val apiCode = extractApiStatusCode(exception)
    if (apiCode != null) return "$leafClass | Code: ${gmsStatusCodeLabel(apiCode)}"
    val authEx = generateSequence(exception) { it.cause }
        .filterIsInstance<FirebaseAuthException>()
        .firstOrNull()
    if (authEx != null) return "$leafClass | Auth: ${authEx.errorCode}"
    if (exception is TimeoutCancellationException) return "TimeoutCancellationException | Timeout"
    if (exception is NoCredentialException) return "NoCredentialException"
    if (exception is GetCredentialCancellationException) return "GetCredentialCancellationException"
    if (exception is GetCredentialException) {
        val shortType = exception.type.substringAfterLast('.').take(48)
        if (shortType.isNotBlank()) return "$leafClass | $shortType"
    }
    return leafClass
}

private fun formatCodeSuffix(code: String?): String =
    if (code.isNullOrBlank()) "" else " [$code]"

internal enum class GoogleSignInStage {
    PRECHECK,
    ACCOUNT_CHOOSER,
    CREDENTIAL_RETRIEVAL,
    FIREBASE_AUTH,
    DASHBOARD_NAVIGATION
}

internal fun classifyGoogleCancellationException(
    exception: Throwable,
    language: AppLanguage,
    stage: GoogleSignInStage = GoogleSignInStage.ACCOUNT_CHOOSER
): GoogleCancellationOutcome {
    val statusCode = extractApiStatusCode(exception)
    val fullText = generateSequence(exception) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()
    val safeCode = extractSafeCredentialDiagnosticCode(exception)
    val suffix = formatCodeSuffix(safeCode)

    val isPlayServicesMissing = statusCode in setOf(1, 2, 3, 9, 17, 18) ||
        fullText.contains("service_missing") ||
        fullText.contains("service_disabled") ||
        fullText.contains("service_version_update_required") ||
        fullText.contains("play services")

    val isNetworkIssue = statusCode == 7 ||
        fullText.contains("network") ||
        fullText.contains("timeout") ||
        fullText.contains("unable to resolve") ||
        fullText.contains("connection")

    val isSignInFailed = statusCode == 12500 ||
        fullText.contains("sign_in_failed") ||
        fullText.contains("12500")

    val isDeveloperError = statusCode in setOf(10, 28444) ||
        fullText.contains("28444") ||
        fullText.contains("developer") ||
        fullText.contains("not configured") ||
        fullText.contains("provider configuration") ||
        fullText.contains("sha") ||
        fullText.contains("fingerprint") ||
        fullText.contains("reauth failed") ||
        fullText.contains("caller") ||
        fullText.contains("10:")

    val isInternalError = statusCode == 8 ||
        fullText.contains("internal_error")

    return when {
        isDeveloperError -> GoogleCancellationOutcome(
            isConfigurationOrSystemFailure = true,
            diagnosticCode = safeCode,
            userMessage = str(
                language,
                "Google Sign-In कॉन्फ़िगरेशन त्रुटि (SHA-1/OAuth मिलान नहीं हुआ)$suffix। कृपया पुनः प्रयास करें या ऊपर ईमेल-पासवर्ड से लॉगिन करें।",
                "Google Sign-In configuration error (SHA-1 or OAuth mismatch)$suffix. Please retry or sign in with Email & Password above."
            )
        )
        isSignInFailed -> GoogleCancellationOutcome(
            isConfigurationOrSystemFailure = true,
            diagnosticCode = safeCode,
            userMessage = str(
                language,
                "Google साइन-इन विफल रहा (OAuth Consent / Play Services त्रुटि)$suffix। कृपया पुनः प्रयास करें या ऊपर ईमेल-पासवर्ड से लॉगिन करें।",
                "Google Sign-In failed (OAuth Consent or Play Services error)$suffix. Please retry or sign in with Email & Password above."
            )
        )
        isPlayServicesMissing -> GoogleCancellationOutcome(
            isConfigurationOrSystemFailure = true,
            diagnosticCode = safeCode,
            userMessage = str(
                language,
                "इस डिवाइस पर Google Play Services उपलब्ध या अपडेट नहीं है$suffix। कृपया Play Services अपडेट करें या ऊपर ईमेल-पासवर्ड से लॉगिन करें।",
                "Google Play Services is unavailable or outdated on this device$suffix. Please update Play Services or use Email & Password above."
            )
        )
        isNetworkIssue -> GoogleCancellationOutcome(
            isConfigurationOrSystemFailure = true,
            diagnosticCode = safeCode,
            userMessage = str(
                language,
                "इंटरनेट कनेक्शन कमजोर या बंद है$suffix। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।",
                "Network error during Google Sign-In$suffix. Please check your internet connection and retry."
            )
        )
        isInternalError -> GoogleCancellationOutcome(
            isConfigurationOrSystemFailure = true,
            diagnosticCode = safeCode,
            userMessage = str(
                language,
                "Google Play Services में आंतरिक त्रुटि हुई$suffix। कृपया पुनः प्रयास करें।",
                "Google Play Services encountered an internal error$suffix. Please try again."
            )
        )
        else -> {
            val detail = sanitizeErrorDetailForDisplay(exception.message)
            val stageHint = if (detail != null) {
                " (Stage: ${stage.name}, $detail)"
            } else {
                " (Stage: ${stage.name})"
            }
            GoogleCancellationOutcome(
                isConfigurationOrSystemFailure = false,
                diagnosticCode = safeCode,
                userMessage = str(
                    language,
                    "Google साइन-इन रद्द कर दिया गया$suffix$stageHint। कृपया पुनः प्रयास करें।",
                    "Google Sign-In was cancelled$suffix$stageHint. Please tap Retry to try again."
                )
            )
        }
    }
}

internal fun mapNoCredentialExceptionMessage(
    exception: NoCredentialException,
    language: AppLanguage
): String {
    val outcome = classifyGoogleCancellationException(exception, language)
    if (outcome.isConfigurationOrSystemFailure) {
        return outcome.userMessage
    }
    val safeCode = extractSafeCredentialDiagnosticCode(exception)
    val suffix = formatCodeSuffix(safeCode)
    return str(
        language,
        "इस डिवाइस पर कोई Google खाता (Account) उपलब्ध नहीं है$suffix। कृपया डिवाइस Settings में Google खाता जोड़ें या ऊपर ईमेल और पासवर्ड से लॉगिन करें।",
        "No Google account is signed in on this device$suffix. Please add a Google account in device Settings or sign in with Email & Password above."
    )
}

internal fun mapGoogleCredentialExceptionMessage(
    exception: GetCredentialException,
    language: AppLanguage
): String {
    val outcome = classifyGoogleCancellationException(exception, language)
    if (outcome.isConfigurationOrSystemFailure) {
        return outcome.userMessage
    }
    val safeCode = extractSafeCredentialDiagnosticCode(exception)
    val suffix = formatCodeSuffix(safeCode)
    val raw = "${exception.type} ${exception.message.orEmpty()}".lowercase()
    return when {
        raw.contains("unsupported") -> str(
            language,
            "इस डिवाइस पर Credential Manager Google साइन-इन समर्थित नहीं है$suffix। कृपया Play Services अपडेट करें या ऊपर ईमेल-पासवर्ड से लॉगिन करें।",
            "Credential Manager Google Sign-In is unsupported on this device$suffix. Please update Play Services or sign in with Email & Password above."
        )
        else -> {
            val detail = sanitizeErrorDetailForDisplay(exception.localizedMessage)
            if (detail != null) {
                str(
                    language,
                    "Google साइन-इन पूरा नहीं हो सका$suffix ($detail)। कृपया पुनः प्रयास करें।",
                    "Google Sign-In could not be completed$suffix ($detail). Please try again."
                )
            } else {
                str(
                    language,
                    "Google साइन-इन पूरा नहीं हो सका$suffix। कृपया पुनः प्रयास करें।",
                    "Google Sign-In could not be completed$suffix. Please try again."
                )
            }
        }
    }
}

internal fun mapGoogleFirebaseExceptionMessage(
    exception: Throwable,
    language: AppLanguage
): String {
    val msg = exception.message.orEmpty().lowercase()
    val suffix = formatCodeSuffix(extractSafeCredentialDiagnosticCode(exception))
    return when {
        exception is TimeoutCancellationException -> str(
            language,
            "Google खाता सत्यापन में समय अधिक लग गया (Timeout)$suffix। कृपया इंटरनेट और Google Play Services जाँचकर पुनः प्रयास करें।",
            "Google account verification timed out$suffix. Please check your internet connection and Google Play Services, then retry."
        )
        msg.contains("app check") ||
            msg.contains("appcheck") ||
            msg.contains("attestation") ||
            msg.contains("play integrity") -> str(
            language,
            "सुरक्षा सत्यापन (Play Integrity / App Check) पूरा नहीं हो सका$suffix। कृपया इंटरनेट जाँचकर पुनः प्रयास करें।",
            "Security verification (Play Integrity / App Check) failed$suffix. Please check your connection and retry."
        )
        exception is FirebaseNetworkException ||
            msg.contains("network") ||
            msg.contains("timeout") -> str(
            language,
            "Firebase से संपर्क नहीं हो सका$suffix। कृपया इंटरनेट जाँचकर पुनः प्रयास करें।",
            "Could not reach Firebase Authentication$suffix. Please check your internet connection and retry."
        )
        exception is FirebaseAuthException -> {
            val mapped = AuthValidator.mapFirebaseAuthException(exception)
            str(language, mapped.messageHi, mapped.messageEn) + suffix
        }
        else -> {
            val detail = sanitizeErrorDetailForDisplay(exception.localizedMessage)
            if (detail != null) {
                str(
                    language,
                    "Google साइन-इन असफल रहा$suffix ($detail)। कृपया पुनः प्रयास करें।",
                    "Google Sign-In failed$suffix ($detail). Please try again."
                )
            } else {
                str(
                    language,
                    "Google साइन-इन असफल रहा$suffix। कृपया पुनः प्रयास करें।",
                    "Google Sign-In failed$suffix. Please try again."
                )
            }
        }
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
    activeManualLock: AtomicBoolean? = null,
    autoSignInLock: AtomicBoolean? = null
): Job? {
    if (activeManualLock?.get() == true) {
        Log.d(TAG, "Auto sign-in skipped: manual Google Sign-In already active")
        return null
    }
    if (Firebase.auth.currentUser != null) {
        Log.d(TAG, "Auto sign-in skipped: Firebase user already signed in uid=${Firebase.auth.currentUser?.uid}")
        onAuthSuccess()
        return null
    }
    val activity = context.findHostActivity()
    if (activity == null) {
        Log.w(TAG, "Auto sign-in skipped: could not unwrap Activity from Context")
        onUnauthenticated()
        return null
    }
    val clientId = resolveDefaultWebClientId(context)
    if (clientId == null) {
        Log.w(TAG, "Auto sign-in skipped: default_web_client_id unavailable")
        onUnauthenticated()
        return null
    }
    if (autoSignInLock != null && !autoSignInLock.compareAndSet(false, true)) {
        Log.d(TAG, "Auto sign-in skipped: another auto sign-in attempt already in flight")
        return null
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    return scope.launch {
        try {
            if (activeManualLock?.get() == true) {
                Log.d(TAG, "Auto sign-in aborted before picker: manual Google Sign-In active")
                return@launch
            }
            val cred = withTimeout(GOOGLE_AUTO_SIGNIN_TIMEOUT_MS) {
                credentialManager.getCredential(activity, request).credential
            }
            if (activeManualLock?.get() == true) {
                Log.d(TAG, "Auto sign-in discarded result because manual Google Sign-In took over")
                return@launch
            }
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken.trim()
                if (!isValidGoogleIdTokenJwt(token)) {
                    Log.w(TAG, "Auto sign-in rejected: invalid/blank Google ID token")
                    onUnauthenticated()
                    return@launch
                }
                withTimeout(GOOGLE_FIREBASE_SIGNIN_TIMEOUT_MS) {
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                }
                Log.i(TAG, "Auto sign-in succeeded uid=${Firebase.auth.currentUser?.uid}")
                onAuthSuccess()
            } else {
                Log.w(TAG, "Auto sign-in ignored non-Google credential type=${cred.type}")
                onUnauthenticated()
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Auto sign-in timed out cleanly: ${e.message}")
            onUnauthenticated()
        } catch (e: CancellationException) {
            Log.d(TAG, "Auto sign-in coroutine cancelled cleanly (superseded or disposed)")
            throw e
        } catch (e: NoCredentialException) {
            Log.d(TAG, "Auto sign-in: no authorized cached credential on device")
            onUnauthenticated()
        } catch (e: GetCredentialCancellationException) {
            Log.d(TAG, "Auto sign-in dismissed (${extractSafeCredentialDiagnosticCode(e)}): ${e.message}")
            onUnauthenticated()
        } catch (e: Exception) {
            Log.w(TAG, "Auto sign-in failed cleanly (${extractSafeCredentialDiagnosticCode(e)}): ${e.javaClass.simpleName}: ${e.message}")
            onUnauthenticated()
        } finally {
            autoSignInLock?.set(false)
        }
    }
}

private suspend fun fetchManualGoogleCredentialWithFallback(
    activity: android.app.Activity,
    credentialManager: CredentialManager,
    clientId: String,
    language: AppLanguage
): androidx.credentials.Credential {
    val primaryOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val primaryRequest = GetCredentialRequest.Builder().addCredentialOption(primaryOption).build()
    Log.d(
        TAG,
        "Stage=${GoogleSignInStage.ACCOUNT_CHOOSER} starting GetSignInWithGoogleOption (sdk=${Build.VERSION.SDK_INT}, activity=${activity.javaClass.simpleName})"
    )
    return try {
        credentialManager.getCredential(activity, primaryRequest).credential
    } catch (e: GetCredentialCancellationException) {
        Log.w(
            TAG,
            "Stage=${GoogleSignInStage.ACCOUNT_CHOOSER} GetSignInWithGoogleOption threw GetCredentialCancellationException (detail=${sanitizeErrorDetailForDisplay(e.message)})"
        )
        throw e
    } catch (e: NoCredentialException) {
        val outcome = classifyGoogleCancellationException(e, language, GoogleSignInStage.ACCOUNT_CHOOSER)
        if (outcome.isConfigurationOrSystemFailure) throw e
        Log.w(
            TAG,
            "Stage=${GoogleSignInStage.ACCOUNT_CHOOSER} GetSignInWithGoogleOption returned bare NoCredentialException; retrying once with GetGoogleIdOption(filterByAuthorizedAccounts=false)"
        )
        val fallbackOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(false)
            .build()
        val fallbackRequest = GetCredentialRequest.Builder().addCredentialOption(fallbackOption).build()
        credentialManager.getCredential(activity, fallbackRequest).credential
    } catch (e: GetCredentialUnsupportedException) {
        Log.w(
            TAG,
            "Stage=${GoogleSignInStage.ACCOUNT_CHOOSER} GetSignInWithGoogleOption unsupported; falling back to GetGoogleIdOption(filterByAuthorizedAccounts=false)"
        )
        val fallbackOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(false)
            .build()
        val fallbackRequest = GetCredentialRequest.Builder().addCredentialOption(fallbackOption).build()
        credentialManager.getCredential(activity, fallbackRequest).credential
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {},
    language: AppLanguage = AppLanguage.HINDI,
    credentialTimeoutMs: Long = GOOGLE_CREDENTIAL_PICKER_TIMEOUT_MS,
    firebaseTimeoutMs: Long = GOOGLE_FIREBASE_SIGNIN_TIMEOUT_MS,
    fetchGoogleIdTokenOverride: (suspend () -> String)? = null,
    signInWithGoogleIdTokenOverride: (suspend (String) -> Unit)? = null,
    onAuthCancelledWithMessage: ((String) -> Unit)? = null,
    priorAutoSignInJob: Job? = null
) {
    val activity = if (fetchGoogleIdTokenOverride == null) {
        context.findHostActivity()
    } else {
        null
    }
    if (fetchGoogleIdTokenOverride == null && activity == null) {
        Log.e(TAG, "Stage=${GoogleSignInStage.PRECHECK} failed: unable to resolve Activity from context=${context.javaClass.name}")
        onAuthError(
            str(
                language,
                "Google साइन-इन प्रारंभ नहीं हो सका (Activity अनुपलब्ध)। कृपया स्क्रीन पुनः खोलकर प्रयास करें।",
                "Unable to start Google Sign-In without an Activity context. Please retry."
            )
        )
        return
    }

    val clientId = resolveDefaultWebClientId(context)
    if (clientId == null || !clientId.endsWith(".apps.googleusercontent.com")) {
        Log.e(TAG, "Stage=${GoogleSignInStage.PRECHECK} failed: default_web_client_id missing or invalid for package=${context.packageName}")
        onAuthError(
            str(
                language,
                "Google Sign-In कॉन्फ़िगरेशन उपलब्ध नहीं है (default_web_client_id)।",
                "Google Sign-In configuration missing: default_web_client_id not found."
            )
        )
        return
    }

    Log.d(
        TAG,
        "Stage=${GoogleSignInStage.PRECHECK} OK: package=${context.packageName}, sdk=${Build.VERSION.SDK_INT}, clientIdSuffix=${clientId.takeLast(32)}"
    )
    scope.launch {
        var currentStage = GoogleSignInStage.ACCOUNT_CHOOSER
        var settled = false
        try {
            if (priorAutoSignInJob != null && priorAutoSignInJob.isActive) {
                Log.d(TAG, "Stage=${GoogleSignInStage.PRECHECK}: awaiting auto sign-in cancellation before opening manual chooser")
                withTimeoutOrNull(1_500L) {
                    priorAutoSignInJob.cancelAndJoin()
                }
            }

            val idToken: String = if (fetchGoogleIdTokenOverride != null) {
                withTimeout(credentialTimeoutMs) { fetchGoogleIdTokenOverride() }.trim()
            } else {
                val cred = withTimeout(credentialTimeoutMs) {
                    fetchManualGoogleCredentialWithFallback(
                        activity = activity!!,
                        credentialManager = credentialManager,
                        clientId = clientId,
                        language = language
                    )
                }
                currentStage = GoogleSignInStage.CREDENTIAL_RETRIEVAL
                Log.d(TAG, "Stage=${GoogleSignInStage.CREDENTIAL_RETRIEVAL} OK: Credential received type=${cred.type}")
                if (cred !is CustomCredential || cred.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    Log.e(TAG, "Stage=${GoogleSignInStage.CREDENTIAL_RETRIEVAL} failed: unexpected credential type=${cred.type}")
                    settled = true
                    onAuthError(
                        str(
                            language,
                            "अमान्य Google क्रेडेंशियल प्राप्त हुआ। कृपया पुनः प्रयास करें।",
                            "Unexpected credential type returned by Google."
                        )
                    )
                    return@launch
                }
                GoogleIdTokenCredential.createFrom(cred.data).idToken.trim()
            }

            if (!isValidGoogleIdTokenJwt(idToken)) {
                Log.e(TAG, "Stage=${GoogleSignInStage.CREDENTIAL_RETRIEVAL} failed: blank or malformed Google ID token")
                settled = true
                onAuthError(
                    str(
                        language,
                        "Google से मान्य ID Token प्राप्त नहीं हुआ। कृपया पुनः प्रयास करें।",
                        "Could not obtain a valid Google ID token. Please retry."
                    )
                )
                return@launch
            }
            Log.d(TAG, "Stage=${GoogleSignInStage.CREDENTIAL_RETRIEVAL} OK: Valid Google ID token JWT extracted")

            currentStage = GoogleSignInStage.FIREBASE_AUTH
            Log.d(TAG, "Stage=${GoogleSignInStage.FIREBASE_AUTH} starting Firebase signInWithCredential")
            withTimeout(firebaseTimeoutMs) {
                if (signInWithGoogleIdTokenOverride != null) {
                    signInWithGoogleIdTokenOverride(idToken)
                } else {
                    val firebaseCred = GoogleAuthProvider.getCredential(idToken, null)
                    val authResult = Firebase.auth.signInWithCredential(firebaseCred).await()
                    val signedInUser = authResult.user ?: Firebase.auth.currentUser
                        ?: throw IllegalStateException("Firebase user missing after signInWithCredential")
                    Log.i(TAG, "Stage=${GoogleSignInStage.FIREBASE_AUTH} OK: Firebase signed in uid=${signedInUser.uid}")
                }
            }

            currentStage = GoogleSignInStage.DASHBOARD_NAVIGATION
            Log.d(TAG, "Stage=${GoogleSignInStage.DASHBOARD_NAVIGATION} handing off to MainActivity session resolution")
            settled = true
            onAuthSuccess()
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Stage=$currentStage timed out: ${sanitizeErrorDetailForDisplay(e.message)}", e)
            settled = true
            onAuthError(mapGoogleFirebaseExceptionMessage(e, language))
        } catch (e: GetCredentialCancellationException) {
            val outcome = classifyGoogleCancellationException(e, language, currentStage)
            Log.w(
                TAG,
                "Stage=$currentStage cancellation (configOrSystem=${outcome.isConfigurationOrSystemFailure}, code=${outcome.diagnosticCode}, detail=${sanitizeErrorDetailForDisplay(e.message)})",
                e
            )
            settled = true
            if (outcome.isConfigurationOrSystemFailure) {
                onAuthError(outcome.userMessage)
            } else if (onAuthCancelledWithMessage != null) {
                onAuthCancelledWithMessage(outcome.userMessage)
            } else {
                onAuthCancelled()
            }
        } catch (e: NoCredentialException) {
            val diagnostic = extractSafeCredentialDiagnosticCode(e)
            Log.w(
                TAG,
                "Stage=$currentStage NoCredentialException ($diagnostic): ${sanitizeErrorDetailForDisplay(e.message)}",
                e
            )
            settled = true
            onAuthError(mapNoCredentialExceptionMessage(e, language))
        } catch (e: GetCredentialException) {
            Log.e(
                TAG,
                "Stage=$currentStage GetCredentialException (type=${e.type}, diagnostic=${extractSafeCredentialDiagnosticCode(e)}): ${sanitizeErrorDetailForDisplay(e.message)}",
                e
            )
            settled = true
            onAuthError(mapGoogleCredentialExceptionMessage(e, language))
        } catch (e: CancellationException) {
            Log.d(TAG, "Stage=$currentStage coroutine cancelled cleanly (activity destroyed or superseded)")
            settled = true
            throw e
        } catch (e: Exception) {
            Log.e(
                TAG,
                "Stage=$currentStage failed (${extractSafeCredentialDiagnosticCode(e)}): ${sanitizeErrorDetailForDisplay(e.message)}",
                e
            )
            settled = true
            onAuthError(mapGoogleFirebaseExceptionMessage(e, language))
        } finally {
            if (!settled) {
                Log.w(TAG, "Stage=$currentStage ended without explicit callback; resetting loading state safely")
                onAuthError(
                    str(
                        language,
                        "Google साइन-इन पूरा नहीं हो सका। कृपया पुनः प्रयास करें।",
                        "Google Sign-In did not complete. Please try again."
                    )
                )
            }
        }
    }
}

suspend fun requestFreshGoogleIdTokenForReauth(
    context: Context,
    credentialManager: CredentialManager,
    language: AppLanguage
): Result<String> {
    val activity = context.findHostActivity()
        ?: return Result.failure(
            IllegalStateException(
                str(
                    language,
                    "Google पुनः सत्यापन प्रारंभ नहीं हो सका (Activity अनुपलब्ध)।",
                    "Unable to start Google re-authentication without an Activity."
                )
            )
        )
    val clientId = resolveDefaultWebClientId(context)
        ?: return Result.failure(
            IllegalStateException(
                str(
                    language,
                    "Google Sign-In कॉन्फ़िगरेशन उपलब्ध नहीं है (default_web_client_id)।",
                    "Google Sign-In configuration missing (default_web_client_id)."
                )
            )
        )
    return try {
        val cred = withTimeout(GOOGLE_CREDENTIAL_PICKER_TIMEOUT_MS) {
            fetchManualGoogleCredentialWithFallback(
                activity = activity,
                credentialManager = credentialManager,
                clientId = clientId,
                language = language
            )
        }
        if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken.trim()
            if (!isValidGoogleIdTokenJwt(idToken)) {
                Result.failure(
                    IllegalStateException(
                        str(language, "Google टोकन प्राप्त नहीं हुआ।", "Could not retrieve Google ID token.")
                    )
                )
            } else {
                Result.success(idToken)
            }
        } else {
            Result.failure(
                IllegalStateException(
                    str(language, "अमान्य Google क्रेडेंशियल प्रकार।", "Unexpected Google credential type.")
                )
            )
        }
    } catch (_: TimeoutCancellationException) {
        Result.failure(
            IllegalStateException(
                str(language, "Google पुनः सत्यापन में समय समाप्त हो गया [Timeout]।", "Google re-authentication timed out [Timeout].")
            )
        )
    } catch (e: GetCredentialCancellationException) {
        val outcome = classifyGoogleCancellationException(e, language)
        Result.failure(IllegalStateException(outcome.userMessage))
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoCredentialException) {
        Result.failure(IllegalStateException(mapNoCredentialExceptionMessage(e, language)))
    } catch (e: GetCredentialException) {
        Result.failure(IllegalStateException(mapGoogleCredentialExceptionMessage(e, language)))
    } catch (e: Exception) {
        Result.failure(
            IllegalStateException(
                mapGoogleFirebaseExceptionMessage(e, language)
            )
        )
    }
}
