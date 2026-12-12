package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.AppLanguage
import com.example.core.CattlePhotoStorage
import com.example.core.QrAndExportUtils
import com.example.core.VetTriageAnswers
import com.example.core.str
import com.example.data.model.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.AiChatMessage
import com.example.ui.viewmodel.AiUiState
import com.example.ui.viewmodel.AiViewModel
import java.util.Locale

enum class AiMode(val labelHi: String, val labelEn: String) {
    ANIMAL_CARE("गाय स्वास्थ्य व फोटो", "Cow Health & Photo"),
    MANAGEMENT("गौशाला सवाल-जवाब", "Goshala Q&A"),
    ACTION_PLAN("AI कार्य योजना", "AI Action Plan"),
    BUSINESS("खाद, उत्पाद व आय", "Compost & Business"),
    ADMIN_SUMMARY("प्रशासक सारांश", "Admin Summary"),
    VOICE_DRAFT("वॉइस ड्राफ्ट", "Voice Draft")
}

@Composable
fun AiAssistantScreen(
    language: AppLanguage,
    session: UserSession,
    summary: PublicSummary,
    cattle: List<Cattle>,
    health: List<HealthRecord>,
    feedLogs: List<FeedAndOperationLog>,
    finance: List<FinancialTransaction>,
    farmers: List<FarmerRecord>,
    farmerTx: List<FarmerTransaction>,
    compost: List<CompostBatch>,
    donations: List<Donation>,
    aiViewModel: AiViewModel,
    initialMode: AiMode = AiMode.MANAGEMENT,
    onSaveCattleDraft: (Cattle) -> Unit,
    onSaveFeedDraft: (FeedAndOperationLog) -> Unit,
    onSaveExpenseDraft: (FinancialTransaction) -> Unit,
    onSaveHealthDraft: (HealthRecord) -> Unit,
    onNavigateToCattleSearch: () -> Unit,
    products: List<GoshalaProduct> = emptyList(),
    staffAccounts: List<StaffAccount> = emptyList(),
    savedVetReports: List<AiVetHealthReport> = emptyList(),
    vetPhoneNumber: String = "",
    onSaveVetPhone: (String) -> Unit = {},
    onSaveVetReport: (AiVetHealthReport) -> Unit = {}
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val uiState by aiViewModel.uiState.collectAsState()
    val messages by aiViewModel.messages.collectAsState()
    val voiceDraft by aiViewModel.voiceDraft.collectAsState()
    val photoState by aiViewModel.photoAnalysisState.collectAsState()
    val workPlanState by aiViewModel.workPlanState.collectAsState()

    LaunchedEffect(messages.size, uiState) {
        if (messages.isNotEmpty()) {
            val lastIndex = listState.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) {
                listState.animateScrollToItem(lastIndex)
            }
        }
    }

    val isPublic = session.role == UserRole.PUBLIC
    val availableModes = remember(session) {
        buildList {
            add(AiMode.ANIMAL_CARE)
            add(AiMode.MANAGEMENT)
            add(AiMode.ACTION_PLAN)
            if (!isPublic && (session.canView(AppModule.PRODUCTION) || session.canView(AppModule.FINANCE))) {
                add(AiMode.BUSINESS)
            }
            if (session.role == UserRole.ADMIN) {
                add(AiMode.ADMIN_SUMMARY)
            }
            if (!isPublic) add(AiMode.VOICE_DRAFT)
        }
    }

    var selectedMode by remember(availableModes) {
        mutableStateOf(if (initialMode in availableModes) initialMode else availableModes.first())
    }
    var selectedCow by remember(cattle) { mutableStateOf<Cattle?>(null) }
    var promptText by remember { mutableStateOf("") }
    var lastSentPrompt by remember { mutableStateOf("") }
    var voiceInputText by remember { mutableStateOf("") }
    var speechError by remember { mutableStateOf<String?>(null) }
    var voiceStatusMessage by remember { mutableStateOf<String?>(null) }
    var isVoiceListening by remember { mutableStateOf(false) }

    // Photo picker, camera capture & veterinary clinical triage state
    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var photoNotes by remember { mutableStateOf("") }
    var triageAnswers by remember(selectedCow?.id, selectedCow?.animalCode) { mutableStateOf(VetTriageAnswers()) }
    var voiceTargetIsSymptoms by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val canSaveVetReport = remember(session, isPublic) {
        !isPublic && (
            session.role == UserRole.ADMIN ||
                session.canAdd(AppModule.HEALTH) ||
                session.canAdd(AppModule.AI) ||
                session.canEdit(AppModule.CATTLE)
            )
    }

    val reportsForSelectedCow = remember(savedVetReports, selectedCow) {
        if (selectedCow == null) {
            emptyList()
        } else {
            savedVetReports.filter { rep ->
                (selectedCow!!.id.isNotBlank() && rep.cattleId == selectedCow!!.id) ||
                    (selectedCow!!.animalCode.isNotBlank() && rep.animalCode.equals(selectedCow!!.animalCode, ignoreCase = true))
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            cameraError = null
            selectedBitmap = decodeScaledBitmap(context, uri, maxDim = 1024)
            aiViewModel.clearPhotoAnalysis()
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            cameraError = null
            selectedBitmap = decodeScaledBitmap(context, uri, maxDim = 1024)
            aiViewModel.clearPhotoAnalysis()
        } else if (!success && uri != null) {
            cameraError = null
        }
    }

    fun launchCameraCapture() {
        try {
            val uri = CattlePhotoStorage.createCameraCaptureUri(context)
            pendingCameraUri = uri
            cameraError = null
            takePictureLauncher.launch(uri)
        } catch (_: Exception) {
            cameraError = str(
                language,
                "कैमरा शुरू नहीं हो सका। कृपया गैलरी से गाय की फोटो चुनें।",
                "Unable to open camera. Please pick a photo from Gallery."
            )
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            cameraError = str(
                language,
                "कैमरा अनुमति आवश्यक है। आप गैलरी से भी गाय की फोटो चुन सकते हैं।",
                "Camera permission is required. You can also select a photo from Gallery."
            )
        }
    }

    fun onCameraClicked() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Speech recognizer launcher (Hindi hi-IN default)
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isVoiceListening = false
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                voiceInputText = spoken
                speechError = null
                voiceStatusMessage = str(language, "आवाज़ से प्राप्त: $spoken", "Captured voice: $spoken")
                if (voiceTargetIsSymptoms) {
                    photoNotes = if (photoNotes.isBlank()) spoken else "$photoNotes, $spoken"
                    voiceTargetIsSymptoms = false
                } else if (selectedMode == AiMode.VOICE_DRAFT) {
                    aiViewModel.createVoiceDraft(spoken, language)
                } else {
                    promptText = spoken
                }
            } else {
                voiceTargetIsSymptoms = false
                voiceStatusMessage = null
                speechError = str(language, "आवाज़ स्पष्ट नहीं मिली। कृपया दोबारा बोलें या टाइप करें।", "Could not recognize speech. Please try again or type.")
            }
        } else {
            voiceStatusMessage = null
        }
    }

    fun launchSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == AppLanguage.HINDI) "hi-IN" else Locale.ENGLISH.toLanguageTag())
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                str(language, "जय भोले गौशाला — कृपया हिंदी में बोलें", "Please speak your Goshala entry or question")
            )
        }
        try {
            speechError = null
            isVoiceListening = true
            voiceStatusMessage = str(language, "वॉइस इनपुट सुन रहा है (हिंदी)...", "Listening for voice input...")
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            isVoiceListening = false
            voiceStatusMessage = null
            speechError = str(
                language,
                "इस डिवाइस पर वॉइस सेवा उपलब्ध नहीं है। कृपया नीचे टाइप करें।",
                "Voice recognition service is unavailable on this device. Please type below."
            )
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchSpeechRecognizer()
        } else {
            isVoiceListening = false
            voiceStatusMessage = null
            speechError = str(
                language,
                "माइक्रोफ़ोन अनुमति अस्वीकृत। आप नीचे लिखकर भी प्रश्न पूछ सकते हैं।",
                "Microphone permission denied. You can still type below."
            )
        }
    }

    fun onMicClicked() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchSpeechRecognizer()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isBusy = uiState is AiUiState.Loading || uiState is AiUiState.Streaming

    fun sendPrompt(text: String = promptText, isRetry: Boolean = false) {
        val trimmed = text.trim()
        if (trimmed.isBlank() || isBusy) return
        lastSentPrompt = trimmed
        if (!isRetry) promptText = ""
        aiViewModel.askAssistant(
            prompt = trimmed,
            modeLabel = str(language, selectedMode.labelHi, selectedMode.labelEn),
            language = language,
            session = session,
            summary = summary,
            cattle = cattle,
            health = health,
            feedLogs = feedLogs,
            finance = finance,
            farmers = farmers,
            farmerTx = farmerTx,
            compost = compost,
            donations = donations,
            products = products,
            selectedCow = selectedCow,
            isRetry = isRetry,
            staffAccounts = staffAccounts,
            savedVetReports = savedVetReports
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("ai_assistant_screen_root")
    ) {
        // Role & Strict Read-Only Safety Banner
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = ForestGreen)
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Saffron,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = str(language, "AI गौशाला सहायक (Gemini)", "AI Goshala Assistant"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = if (isPublic) {
                            str(
                                language,
                                "सार्वजनिक सहायता: गाय देखभाल, फोटो जाँच व स्वीकृत गौशाला जानकारी (केवल सलाह)",
                                "Public Mode: Cow care, photo check & approved goshala guidance (Read-only)"
                            )
                        } else {
                            str(
                                language,
                                "केवल सलाह मोड: AI किसी भी रिकॉर्ड को अपने आप बदलता या डिलीट नहीं करता।",
                                "Read-only Guidance: AI never edits, deletes, or saves records automatically."
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Golden
                    )
                }
                if (messages.isNotEmpty()) {
                    IconButton(
                        onClick = { aiViewModel.clearChat() },
                        modifier = Modifier.testTag("ai_clear_chat_btn")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = str(language, "चैट साफ़ करें", "Clear chat"), tint = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Mode Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            availableModes.forEach { mode ->
                FilterChip(
                    selected = selectedMode == mode,
                    onClick = { selectedMode = mode },
                    label = { Text(str(language, mode.labelHi, mode.labelEn)) },
                    modifier = Modifier.testTag("ai_mode_${mode.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("ai_content_list"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            // 1. OPTIONAL COW RECORD SELECTOR (Read-only context for Photo Health & Health/Management Q&A)
            if (selectedMode == AiMode.ANIMAL_CARE || selectedMode == AiMode.MANAGEMENT) {
                item {
                    CowContextSelectorCard(
                        language = language,
                        cattle = cattle,
                        health = health,
                        selectedCow = selectedCow,
                        isPublic = isPublic,
                        onSelectCow = { cow -> selectedCow = cow }
                    )
                }
            }

            // 2. ANIMAL CARE ADVANCED AI VETERINARY PANEL (Camera + Gallery + Triage + Saved Cow Reports + Vet Call)
            if (selectedMode == AiMode.ANIMAL_CARE) {
                item {
                    PhotoHealthCheckCard(
                        language = language,
                        selectedCow = selectedCow,
                        selectedBitmap = selectedBitmap,
                        notes = photoNotes,
                        cameraError = cameraError,
                        photoState = photoState,
                        onNotesChange = { photoNotes = it },
                        onPickPhoto = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onCapturePhoto = { onCameraClicked() },
                        onClearPhoto = {
                            selectedBitmap = null
                            photoNotes = ""
                            triageAnswers = VetTriageAnswers()
                            cameraError = null
                            aiViewModel.clearPhotoAnalysis()
                        },
                        onAnalyze = {
                            aiViewModel.analyzeHealthReport(
                                bitmap = selectedBitmap,
                                notes = photoNotes,
                                language = language,
                                selectedCow = selectedCow,
                                cowHealthRecords = health,
                                isPublic = isPublic,
                                triageAnswers = triageAnswers,
                                savedVetReports = savedVetReports,
                                useCowSavedPhotoIfAvailable = true
                            )
                        },
                        triageAnswers = triageAnswers,
                        onTriageAnswersChange = { triageAnswers = it },
                        vetPhoneNumber = vetPhoneNumber,
                        onSaveVetPhone = onSaveVetPhone,
                        canSaveVetReport = canSaveVetReport,
                        onSaveVetReport = onSaveVetReport,
                        onVoiceSymptomClick = {
                            voiceTargetIsSymptoms = true
                            onMicClicked()
                        },
                        session = session
                    )
                }
                if (!isPublic && selectedCow != null) {
                    item {
                        SavedCowVetReportsCard(
                            language = language,
                            selectedCow = selectedCow,
                            reportsForCow = reportsForSelectedCow
                        )
                    }
                }
                item {
                    EmergencyVetCallBanner(
                        language = language,
                        assessment = null,
                        vetPhoneNumber = vetPhoneNumber,
                        onSaveVetPhone = onSaveVetPhone,
                        showCompactWhenNormal = true
                    )
                }
            }

            // 2B. DEDICATED AI WORK PLAN PANEL (Daily / Weekly / Monthly Structured Work Plan Card)
            if (selectedMode == AiMode.ACTION_PLAN) {
                item {
                    WorkPlanPanel(
                        language = language,
                        workPlanState = workPlanState,
                        onGeneratePlan = { focus, horizon ->
                            aiViewModel.generateDailyWorkPlan(
                                language = language,
                                session = session,
                                summary = summary,
                                cattle = cattle,
                                health = health,
                                feedLogs = feedLogs,
                                finance = finance,
                                farmers = farmers,
                                farmerTx = farmerTx,
                                compost = compost,
                                donations = donations,
                                products = products,
                                selectedCow = selectedCow,
                                focusTopic = focus,
                                planHorizon = horizon,
                                staffAccounts = staffAccounts
                            )
                        }
                    )
                }
            }

            // 3. VOICE DRAFT MODE PANEL (Explicit user confirmation required before saving)
            if (selectedMode == AiMode.VOICE_DRAFT && !isPublic) {
                item {
                    VoiceDraftPanel(
                        language = language,
                        session = session,
                        voiceInputText = voiceInputText,
                        onVoiceTextChange = { voiceInputText = it },
                        speechError = speechError,
                        isLoading = uiState is AiUiState.Loading,
                        draft = voiceDraft,
                        onMicClick = { onMicClicked() },
                        onGenerateDraft = { aiViewModel.createVoiceDraft(voiceInputText, language) },
                        onDiscardDraft = { aiViewModel.clearVoiceDraft() },
                        onConfirmDraft = { confirmed ->
                            val today = QrAndExportUtils.todayIso()
                            when (confirmed.draftType) {
                                "CATTLE_ENTRY" -> {
                                    onSaveCattleDraft(
                                        Cattle(
                                            animalCode = "JBG-${System.currentTimeMillis().toString().takeLast(4)}",
                                            name = confirmed.title.ifBlank { "गौवंश" },
                                            category = "COW",
                                            weightKg = confirmed.quantity,
                                            entryDate = today,
                                            notes = confirmed.notes,
                                            createdBy = session.uid
                                        )
                                    )
                                }
                                "FEED_LOG" -> {
                                    onSaveFeedDraft(
                                        FeedAndOperationLog(
                                            logDate = today,
                                            greenFodderKg = confirmed.quantity,
                                            taskTitle = confirmed.title,
                                            notes = confirmed.notes,
                                            assignedStaffName = session.displayName,
                                            recordedBy = session.uid
                                        )
                                    )
                                }
                                "EXPENSE" -> {
                                    onSaveExpenseDraft(
                                        FinancialTransaction(
                                            txType = "EXPENSE",
                                            category = "OTHER",
                                            amountInr = confirmed.amountInr,
                                            partyName = confirmed.title,
                                            description = confirmed.notes,
                                            dateStr = today,
                                            recordedBy = session.uid
                                        )
                                    )
                                }
                                "HEALTH_NOTE" -> {
                                    val firstCattle = selectedCow ?: cattle.firstOrNull()
                                    onSaveHealthDraft(
                                        HealthRecord(
                                            cattleId = firstCattle?.id ?: "GENERAL",
                                            cattleName = firstCattle?.name ?: confirmed.title,
                                            animalCode = firstCattle?.animalCode ?: "",
                                            recordType = "TREATMENT",
                                            title = confirmed.title,
                                            costInr = confirmed.amountInr,
                                            notes = confirmed.notes,
                                            recordedBy = session.uid
                                        )
                                    )
                                }
                                "SEARCH" -> onNavigateToCattleSearch()
                            }
                            aiViewModel.clearVoiceDraft()
                        }
                    )
                }
            }

            // 4. QUICK SUGGESTION CHIPS FOR CURRENT MODE (All 13 Goshala Q&A topics + Action Plan)
            item {
                val quickPrompts = remember(selectedMode, language, isPublic, selectedCow) {
                    when (selectedMode) {
                        AiMode.ANIMAL_CARE -> buildList {
                            if (selectedCow != null) {
                                add(
                                    str(
                                        language,
                                        "${selectedCow!!.name} (${selectedCow!!.animalCode}) की स्वास्थ्य रिपोर्ट, पिछला उपचार और टीकाकरण स्थिति बताएं",
                                        "Summarize health report, past treatment & vaccination for ${selectedCow!!.name}"
                                    )
                                )
                            }
                            add(str(language, "बीमार गाय की देखभाल कैसे करें?", "How to care for a sick cow?"))
                            add(str(language, "गाय को दस्त होने पर क्या सावधानी रखें?", "Precautions when a cow has diarrhea"))
                            add(str(language, "गाय खाना क्यों नहीं खा रही?", "Why is a cow not eating?"))
                            add(str(language, "बछड़े की देखभाल कैसे करें?", "How to care for a newborn calf?"))
                            add(str(language, "टीकाकरण कब कराना चाहिए?", "When should vaccination be done?"))
                            add(str(language, "गर्मी और सर्दी में गायों की देखभाल कैसे करें?", "Summer & winter care for cows"))
                        }
                        AiMode.MANAGEMENT -> if (isPublic) {
                            listOf(
                                str(language, "नमस्ते, क्या आप जय भोले गौशाला सहायक हैं?", "Hello, are you Jay Bhole Goshala Assistant?"),
                                str(language, "गौशाला में गोद लेने के लिए कौन-सी गाय उपलब्ध हैं?", "Which cows are available for adoption?"),
                                str(language, "गोबर से खाद, कंडे और धूपबत्ती कैसे बनाएँ?", "How to make compost, kande & dhoop from dung?"),
                                str(language, "गौशाला में साफ-सफाई और गायों की देखभाल कैसे रखें?", "How to maintain cleanliness & cow care?"),
                                str(language, "गर्मी और सर्दी में गायों की देखभाल कैसे करें?", "Summer & winter care for cows")
                            )
                        } else {
                            listOf(
                                str(language, "नमस्ते, क्या आप जय भोले गौशाला सहायक हैं?", "Hello, are you Jay Bhole Goshala Assistant?"),
                                str(language, "50 गायों के लिए रोज़ कितना भूसा, हरा चारा और पानी चाहिए?", "Daily bhusa, green fodder & water for 50 cows?"),
                                str(language, "गोशाला की सफाई, टीकाकरण रिकॉर्ड और बीमारी रोकथाम कैसे करें?", "Shed cleaning, vaccination record & disease prevention?"),
                                str(language, "कर्मचारियों की जिम्मेदारी और गोबर से जैविक खाद बनाने का तरीका बताएं", "Staff responsibilities & organic compost making guide"),
                                str(language, "गौशाला का खर्च कम करने और उत्पादों से आय बढ़ाने के उपाय बताएं", "How to reduce goshala expenses & increase income?"),
                                str(language, "गौशाला के लिए सरकारी योजना और जरूरी दस्तावेज मार्गदर्शन दें", "Government schemes & required documents for Goshala"),
                                str(language, "कुल गाय, बैल, बछड़े, स्टाफ और बीमार गायों की वास्तविक स्थिति बताएं", "Real status of cows, bulls, calves, staff & sick cattle")
                            )
                        }
                        AiMode.ACTION_PLAN -> listOf(
                            str(language, "गौशाला के लिए दैनिक कार्य योजना बनाएँ", "Create daily goshala work plan"),
                            str(language, "गौशाला के लिए साप्ताहिक कार्य योजना बनाएँ", "Create weekly goshala work plan"),
                            str(language, "गौशाला के लिए मासिक कार्य योजना बनाएँ", "Create monthly goshala work plan"),
                            str(language, "गोबर संग्रह, खाद निर्माण और उत्पाद बिक्री की कार्य योजना दें", "Dung collection, compost & product sales plan")
                        )
                        AiMode.BUSINESS -> listOf(
                            str(language, "गोबर से खाद कैसे बनाएँ?", "How to make organic compost from cow dung?"),
                            str(language, "गोबर से कंडे, गोबर की लकड़ी और धूपबत्ती कैसे बनाएँ?", "How to make kande, gau-kashtha & dhoop?"),
                            str(language, "गौशाला के उत्पाद कैसे तैयार करें और बेचें?", "How to prepare and sell goshala products?"),
                            str(language, "गौशाला के खर्च कम और आमदनी को कैसे बेहतर करें?", "How to reduce expenses and improve income?"),
                            str(language, "किसान से चारा खरीद और उत्पाद बिक्री लेन-देन का सारांश दें", "Summarize farmer fodder purchases & product sales")
                        )
                        AiMode.ADMIN_SUMMARY -> listOf(
                            str(language, "कुल गाय-बैल-बछड़े, बीमार गायें, आज का चारा, स्टॉक, आय-व्यय और दान का वास्तविक सारांश दें", "Full verified summary of cattle, feed, finance & donations"),
                            str(language, "गोबर उत्पादन, खाद-उत्पाद स्टॉक और किसान लेन-देन की स्थिति बताएं", "Dung production, compost stock & farmer ledger status"),
                            str(language, "खर्च कम करने और आज के जरूरी कार्यों की प्रशासक कार्य योजना बनाएँ", "Admin cost-saving & today's priority plan")
                        )
                        AiMode.VOICE_DRAFT -> listOf(
                            str(language, "आज 120 किलो हरा चारा दिया गया", "Logged 120 kg green fodder today"),
                            str(language, "चारे के लिए 1500 रुपये खर्च हुए", "Spent 1500 INR on fodder")
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickPrompts.forEach { q ->
                        SuggestionChip(
                            onClick = {
                                if (selectedMode == AiMode.VOICE_DRAFT) {
                                    voiceInputText = q
                                    aiViewModel.createVoiceDraft(q, language)
                                } else {
                                    sendPrompt(q)
                                }
                            },
                            label = { Text(q, maxLines = 1) }
                        )
                    }
                }
            }

            // 5. CHAT HISTORY
            itemsIndexed(messages) { idx, msg ->
                ChatBubble(
                    message = msg,
                    language = language,
                    copyTag = if (!msg.isUser) "ai_copy_msg_$idx" else null,
                    shareTag = if (!msg.isUser) "ai_share_msg_$idx" else null,
                    vetPhoneNumber = vetPhoneNumber,
                    onSaveVetPhone = onSaveVetPhone
                )
            }

            // 6. STREAMING / LOADING / SUCCESS / ERROR FEEDBACK
            when (val state = uiState) {
                is AiUiState.Loading -> {
                    item {
                        Row(
                            modifier = Modifier
                                .padding(8.dp)
                                .testTag("ai_chat_loading"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(str(language, "AI जवाब तैयार कर रहा है...", "AI is preparing your answer..."), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                is AiUiState.Streaming -> {
                    item {
                        Box(modifier = Modifier.testTag("ai_chat_streaming")) {
                            ChatBubble(
                                message = AiChatMessage(
                                    isUser = false,
                                    text = state.text,
                                    modeLabel = str(language, selectedMode.labelHi, selectedMode.labelEn),
                                    cowContextLabel = selectedCow?.let { "${it.name} (${it.animalCode})" }.orEmpty(),
                                    sources = state.sources,
                                    riskLevel = state.riskLevel,
                                    requiresImmediateVetCall = state.riskLevel == com.example.core.VetRiskLevel.EMERGENCY,
                                    usedGoogleSearch = state.usedGoogleSearch,
                                    searchAttempted = state.searchAttempted
                                ),
                                language = language,
                                vetPhoneNumber = vetPhoneNumber,
                                onSaveVetPhone = onSaveVetPhone
                            )
                        }
                    }
                }
                is AiUiState.Success -> {
                    if (messages.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .testTag("ai_chat_success_badge"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = str(language, "AI उत्तर सफलतापूर्वक प्राप्त हुआ (केवल मार्गदर्शन हेतु)", "AI response received (guidance only)"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForestGreen
                                )
                            }
                        }
                    }
                }
                is AiUiState.Error -> {
                    item {
                        val allowRetry = state.canRetry && lastSentPrompt.isNotBlank()
                        AiDiagnosticErrorCard(
                            language = language,
                            message = state.message,
                            diagnosticDetail = state.diagnosticDetail,
                            containerTag = "ai_chat_error",
                            retryTag = if (allowRetry) "ai_chat_retry_btn" else null,
                            retryLabel = str(language, "पुनः प्रयास करें", "Retry"),
                            onRetry = if (allowRetry) {
                                { sendPrompt(lastSentPrompt, isRetry = true) }
                            } else null
                        )
                    }
                }
                else -> Unit
            }
        }

        // Clear Voice Input Status / Error Strip (visible in all modes)
        if (isVoiceListening || !voiceStatusMessage.isNullOrBlank() || !speechError.isNullOrBlank()) {
            val isErr = !speechError.isNullOrBlank()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isErr) MaterialTheme.colorScheme.errorContainer else SoftSaffronTint,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("ai_voice_status_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isErr) Icons.Default.MicOff else Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = if (isErr) MaterialTheme.colorScheme.error else Saffron,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = speechError ?: voiceStatusMessage.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else DarkText,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            speechError = null
                            voiceStatusMessage = null
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = str(language, "बंद करें", "Dismiss"),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Bottom Input Bar
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 3.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onMicClicked() },
                    modifier = Modifier.testTag("ai_mic_button")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = str(language, "हिंदी में बोलें", "Voice input"), tint = Saffron)
                }
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = {
                        Text(
                            str(language, "हिंदी या Hinglish में पूछें: चारा, गाय देखभाल, योजना...", "Ask in Hindi or Hinglish: fodder, cow care, work plan..."),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendPrompt() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_prompt_input"),
                    shape = RoundedCornerShape(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                FilledIconButton(
                    onClick = { sendPrompt() },
                    enabled = promptText.isNotBlank() && !isBusy,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ForestGreen),
                    modifier = Modifier.testTag("ai_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = str(language, "भेजें", "Send"), tint = Color.White)
                }
            }
        }
    }
}

private fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.isMutableRequired = true
                val width = info.size.width
                val height = info.size.height
                val maxSide = maxOf(width, height)
                if (maxSide > maxDim && maxSide > 0) {
                    val ratio = maxDim.toFloat() / maxSide.toFloat()
                    decoder.setTargetSize(
                        (width * ratio).toInt().coerceAtLeast(1),
                        (height * ratio).toInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null
            var sampleSize = 1
            while ((origW / sampleSize) > maxDim * 2 || (origH / sampleSize) > maxDim * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null
            val maxSide = maxOf(raw.width, raw.height)
            if (maxSide <= maxDim) return raw
            val ratio = maxDim.toFloat() / maxSide.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                raw,
                (raw.width * ratio).toInt().coerceAtLeast(1),
                (raw.height * ratio).toInt().coerceAtLeast(1),
                true
            )
            if (scaled !== raw) raw.recycle()
            scaled
        }
    } catch (_: Exception) {
        null
    }
}
