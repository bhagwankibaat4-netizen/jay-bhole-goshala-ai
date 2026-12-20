package com.example.core

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

tailrec fun Context?.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

private fun runOnMainThread(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        Handler(Looper.getMainLooper()).post(block)
    }
}

enum class AdInterstitialStatus {
    IDLE,
    LOADING,
    READY,
    SHOWING,
    FAILED
}

data class AdInterstitialUiState(
    val status: AdInterstitialStatus = AdInterstitialStatus.IDLE,
    val lastError: String = "",
    val shownCount: Int = 0,
    val loadAttempts: Int = 0
)

/**
 * Manages AdMob Interstitial Ads with strict safety rules:
 * - Never shows on Login, Donation, UPI/QR Payment, or Cattle/QR Scanner screens.
 * - Frequency-capped (cooldown + minimum screen transitions + max per session).
 * - Single-flight loading guard prevents duplicate InterstitialAd.load() calls.
 * - Never crashes on load/show failure or missing Play Services.
 */
object AdMobInterstitialManager {
    private const val TAG = "AdMobInterstitial"

    const val INTERSTITIAL_COOLDOWN_MS: Long = 120_000L
    const val MIN_TRANSITIONS_BEFORE_SHOW: Int = 3
    const val MAX_INTERSTITIALS_PER_SESSION: Int = 3

    val SENSITIVE_NO_AD_ROUTES: Set<String> = setOf(
        "login",
        "auth_loading",
        "auth_error",
        "donations",
        "cattle" // hosts QR scanner & cow ID card flows
    )

    val DASHBOARD_RETURN_ROUTES: Set<String> = setOf(
        "public_dashboard",
        "admin_dashboard",
        "staff_dashboard"
    )

    private val _state = MutableStateFlow(AdInterstitialUiState())
    val state: StateFlow<AdInterstitialUiState> = _state.asStateFlow()

    private val isLoading = AtomicBoolean(false)
    private val isShowing = AtomicBoolean(false)
    private val loadAttempts = AtomicInteger(0)

    @Volatile
    private var loadedInterstitial: InterstitialAd? = null

    @Volatile
    private var loadedCustomHandle: Any? = null

    @Volatile
    private var eligibleTransitions: Int = 0

    @Volatile
    private var lastShownAtMs: Long = 0L

    fun isRouteSensitive(route: String?): Boolean =
        route == null || route in SENSITIVE_NO_AD_ROUTES

    fun isAdReady(): Boolean = loadedInterstitial != null || loadedCustomHandle != null

    fun attemptCount(): Int = loadAttempts.get()

    fun preload(
        context: Context,
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        adUnitId: String = AdMobConfig.activeInterstitialAdUnitId(),
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = AdMobConfig.USE_LIVE_ADS,
        customLoader: ((String, onLoaded: (Any) -> Unit, onFailed: (String) -> Unit) -> Unit)? = null
    ): Boolean {
        if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && useLiveAds && adUnitId == AdMobConfig.TEST_INTERSTITIAL_AD_UNIT_ID)) {
            return false
        }
        if (isAdReady() || isShowing.get()) {
            return false
        }
        if (!isLoading.compareAndSet(false, true)) {
            return false
        }

        val appContext = context.applicationContext ?: context
        AdMobInitializer.initializeOnce(appContext, adsEnabled = adsEnabled)
        val attempts = loadAttempts.incrementAndGet()
        _state.value = _state.value.copy(
            status = AdInterstitialStatus.LOADING,
            lastError = "",
            loadAttempts = attempts
        )

        if (customLoader != null) {
            return try {
                customLoader(
                    adUnitId,
                    { handle ->
                        loadedCustomHandle = handle
                        isLoading.set(false)
                        _state.value = _state.value.copy(
                            status = AdInterstitialStatus.READY,
                            lastError = ""
                        )
                    },
                    { err ->
                        loadedCustomHandle = null
                        isLoading.set(false)
                        _state.value = _state.value.copy(
                            status = AdInterstitialStatus.FAILED,
                            lastError = err
                        )
                    }
                )
                true
            } catch (t: Throwable) {
                Log.w(TAG, "Interstitial preload failed safely", t)
                isLoading.set(false)
                _state.value = _state.value.copy(
                    status = AdInterstitialStatus.FAILED,
                    lastError = t.message ?: "Interstitial load error"
                )
                false
            }
        }

        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            isLoading.set(false)
            _state.value = _state.value.copy(
                status = AdInterstitialStatus.FAILED,
                lastError = "Robolectric runtime"
            )
            return false
        }

        return try {
            runOnMainThread {
                runCatching {
                    InterstitialAd.load(
                        appContext,
                        adUnitId,
                        AdRequest.Builder().build(),
                        object : InterstitialAdLoadCallback() {
                            override fun onAdLoaded(ad: InterstitialAd) {
                                loadedInterstitial = ad
                                isLoading.set(false)
                                _state.value = _state.value.copy(
                                    status = AdInterstitialStatus.READY,
                                    lastError = ""
                                )
                            }

                            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                Log.w(TAG, "Interstitial failed to load (${loadAdError.code}): ${loadAdError.message}")
                                loadedInterstitial = null
                                isLoading.set(false)
                                _state.value = _state.value.copy(
                                    status = AdInterstitialStatus.FAILED,
                                    lastError = loadAdError.message
                                )
                            }
                        }
                    )
                }.onFailure { err ->
                    Log.w(TAG, "InterstitialAd.load threw safely", err)
                    loadedInterstitial = null
                    isLoading.set(false)
                    _state.value = _state.value.copy(
                        status = AdInterstitialStatus.FAILED,
                        lastError = err.message ?: "Interstitial load failed"
                    )
                }
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Interstitial scheduling failed safely", t)
            isLoading.set(false)
            _state.value = _state.value.copy(
                status = AdInterstitialStatus.FAILED,
                lastError = t.message ?: "Interstitial error"
            )
            false
        }
    }

    /**
     * Evaluates a screen navigation transition and shows an Interstitial ONLY when:
     * - Neither source nor destination is sensitive (Login / Donations / UPI / QR Scanner).
     * - Destination is a Dashboard return screen (natural transition break).
     * - Frequency cap and cooldown are respected.
     */
    fun onRouteTransition(
        activity: Activity?,
        fromRoute: String?,
        toRoute: String,
        nowMs: Long = System.currentTimeMillis(),
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        adUnitId: String = AdMobConfig.activeInterstitialAdUnitId(),
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = AdMobConfig.USE_LIVE_ADS,
        customLoader: ((String, (Any) -> Unit, (String) -> Unit) -> Unit)? = null,
        customShower: ((Any, onDismissed: () -> Unit, onFailed: (String) -> Unit) -> Unit)? = null
    ): Boolean {
        if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && useLiveAds && adUnitId == AdMobConfig.TEST_INTERSTITIAL_AD_UNIT_ID)) {
            return false
        }
        if (fromRoute == null || fromRoute == toRoute) {
            return false
        }
        if (isRouteSensitive(fromRoute) || isRouteSensitive(toRoute)) {
            return false
        }

        eligibleTransitions++

        if (toRoute !in DASHBOARD_RETURN_ROUTES) {
            if (!isAdReady() && activity != null) {
                preload(activity, adsEnabled, adUnitId, isDebugBuild, useLiveAds, customLoader)
            }
            return false
        }

        val currentShown = _state.value.shownCount
        val cooldownSatisfied = lastShownAtMs == 0L || (nowMs - lastShownAtMs) >= INTERSTITIAL_COOLDOWN_MS
        val transitionsSatisfied = eligibleTransitions >= MIN_TRANSITIONS_BEFORE_SHOW
        if (currentShown >= MAX_INTERSTITIALS_PER_SESSION || !cooldownSatisfied || !transitionsSatisfied) {
            if (!isAdReady() && activity != null) {
                preload(activity, adsEnabled, adUnitId, isDebugBuild, useLiveAds, customLoader)
            }
            return false
        }

        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            return false
        }

        if (!isAdReady()) {
            preload(activity, adsEnabled, adUnitId, isDebugBuild, useLiveAds, customLoader)
            return false
        }

        if (!isShowing.compareAndSet(false, true)) {
            return false
        }

        val customHandle = loadedCustomHandle
        val sdkAd = loadedInterstitial
        loadedCustomHandle = null
        loadedInterstitial = null

        _state.value = _state.value.copy(status = AdInterstitialStatus.SHOWING)

        if (customHandle != null && customShower != null) {
            return try {
                customShower(
                    customHandle,
                    {
                        lastShownAtMs = nowMs
                        eligibleTransitions = 0
                        isShowing.set(false)
                        _state.value = _state.value.copy(
                            status = AdInterstitialStatus.IDLE,
                            shownCount = _state.value.shownCount + 1
                        )
                    },
                    { err ->
                        isShowing.set(false)
                        _state.value = _state.value.copy(
                            status = AdInterstitialStatus.FAILED,
                            lastError = err
                        )
                    }
                )
                true
            } catch (t: Throwable) {
                isShowing.set(false)
                _state.value = _state.value.copy(
                    status = AdInterstitialStatus.FAILED,
                    lastError = t.message ?: "Interstitial show failed"
                )
                false
            }
        }

        if (sdkAd == null) {
            isShowing.set(false)
            _state.value = _state.value.copy(status = AdInterstitialStatus.IDLE)
            return false
        }

        return try {
            sdkAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    sdkAd.fullScreenContentCallback = null
                    lastShownAtMs = System.currentTimeMillis()
                    eligibleTransitions = 0
                    isShowing.set(false)
                    _state.value = _state.value.copy(
                        status = AdInterstitialStatus.IDLE,
                        shownCount = _state.value.shownCount + 1
                    )
                    preload(activity.applicationContext ?: activity, adsEnabled, adUnitId, isDebugBuild, useLiveAds)
                }

                override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                    Log.w(TAG, "Interstitial failed to show (${adError.code}): ${adError.message}")
                    sdkAd.fullScreenContentCallback = null
                    isShowing.set(false)
                    _state.value = _state.value.copy(
                        status = AdInterstitialStatus.FAILED,
                        lastError = adError.message
                    )
                }
            }
            sdkAd.show(activity)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Interstitial show threw safely", t)
            sdkAd.fullScreenContentCallback = null
            isShowing.set(false)
            _state.value = _state.value.copy(
                status = AdInterstitialStatus.FAILED,
                lastError = t.message ?: "Interstitial show failed"
            )
            false
        }
    }

    internal fun resetForTesting() {
        loadedInterstitial = null
        loadedCustomHandle = null
        isLoading.set(false)
        isShowing.set(false)
        loadAttempts.set(0)
        eligibleTransitions = 0
        lastShownAtMs = 0L
        _state.value = AdInterstitialUiState()
    }
}

enum class AdRewardedStatus {
    IDLE,
    LOADING,
    READY,
    SHOWING,
    REWARD_EARNED,
    DISMISSED_EARLY,
    FAILED
}

data class AdRewardedUiState(
    val status: AdRewardedStatus = AdRewardedStatus.IDLE,
    val rewardCount: Int = 0,
    val lastRewardAmount: Int = 0,
    val lastRewardType: String = "",
    val errorMessageHi: String = "",
    val errorMessageEn: String = "",
    val loadAttempts: Int = 0
)

/**
 * Manages AdMob Rewarded Video Ads with strict opt-in & completion guarantees:
 * - Runs ONLY when the user explicitly clicks the voluntary button.
 * - Grants reward ONLY when Google Mobile Ads invokes OnUserEarnedRewardListener (full video watched).
 * - Never grants reward on early dismissal or failure.
 * - Prevents duplicate concurrent load/show calls and never crashes on error.
 */
object AdMobRewardedManager {
    private const val TAG = "AdMobRewarded"

    private val _state = MutableStateFlow(AdRewardedUiState())
    val state: StateFlow<AdRewardedUiState> = _state.asStateFlow()

    private val isLoading = AtomicBoolean(false)
    private val isShowing = AtomicBoolean(false)
    private val loadAttempts = AtomicInteger(0)

    @Volatile
    private var loadedRewardedAd: RewardedAd? = null

    @Volatile
    private var loadedCustomHandle: Any? = null

    fun isAdReady(): Boolean = loadedRewardedAd != null || loadedCustomHandle != null

    fun attemptCount(): Int = loadAttempts.get()

    fun preload(
        context: Context,
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        adUnitId: String = AdMobConfig.activeRewardedAdUnitId(),
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = AdMobConfig.USE_LIVE_ADS,
        customLoader: ((String, onLoaded: (Any) -> Unit, onFailed: (String) -> Unit) -> Unit)? = null
    ): Boolean {
        if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && useLiveAds && adUnitId == AdMobConfig.TEST_REWARDED_AD_UNIT_ID)) {
            return false
        }
        if (isAdReady() || isShowing.get()) {
            return false
        }
        if (!isLoading.compareAndSet(false, true)) {
            return false
        }

        val appContext = context.applicationContext ?: context
        AdMobInitializer.initializeOnce(appContext, adsEnabled = adsEnabled)
        val attempts = loadAttempts.incrementAndGet()
        _state.value = _state.value.copy(
            status = AdRewardedStatus.LOADING,
            errorMessageHi = "",
            errorMessageEn = "",
            loadAttempts = attempts
        )

        if (customLoader != null) {
            return try {
                customLoader(
                    adUnitId,
                    { handle ->
                        loadedCustomHandle = handle
                        isLoading.set(false)
                        _state.value = _state.value.copy(
                            status = AdRewardedStatus.READY,
                            errorMessageHi = "",
                            errorMessageEn = ""
                        )
                    },
                    { err ->
                        loadedCustomHandle = null
                        isLoading.set(false)
                        _state.value = _state.value.copy(
                            status = AdRewardedStatus.FAILED,
                            errorMessageHi = "वीडियो विज्ञापन अभी उपलब्ध नहीं है। कृपया थोड़ी देर बाद प्रयास करें।",
                            errorMessageEn = err.ifBlank { "Rewarded video unavailable right now. Please try later." }
                        )
                    }
                )
                true
            } catch (t: Throwable) {
                isLoading.set(false)
                _state.value = _state.value.copy(
                    status = AdRewardedStatus.FAILED,
                    errorMessageHi = "वीडियो विज्ञापन लोड नहीं हो सका।",
                    errorMessageEn = t.message ?: "Failed to load rewarded video."
                )
                false
            }
        }

        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            isLoading.set(false)
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "वीडियो विज्ञापन अभी उपलब्ध नहीं है।",
                errorMessageEn = "Rewarded video unavailable in test runtime."
            )
            return false
        }

        return try {
            runOnMainThread {
                runCatching {
                    RewardedAd.load(
                        appContext,
                        adUnitId,
                        AdRequest.Builder().build(),
                        object : RewardedAdLoadCallback() {
                            override fun onAdLoaded(ad: RewardedAd) {
                                loadedRewardedAd = ad
                                isLoading.set(false)
                                _state.value = _state.value.copy(
                                    status = AdRewardedStatus.READY,
                                    errorMessageHi = "",
                                    errorMessageEn = ""
                                )
                            }

                            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                Log.w(TAG, "Rewarded ad failed to load (${loadAdError.code}): ${loadAdError.message}")
                                loadedRewardedAd = null
                                isLoading.set(false)
                                _state.value = _state.value.copy(
                                    status = AdRewardedStatus.FAILED,
                                    errorMessageHi = "वीडियो विज्ञापन अभी उपलब्ध नहीं है। कृपया बाद में प्रयास करें।",
                                    errorMessageEn = loadAdError.message.ifBlank { "Rewarded ad failed to load." }
                                )
                            }
                        }
                    )
                }.onFailure { err ->
                    Log.w(TAG, "RewardedAd.load threw safely", err)
                    loadedRewardedAd = null
                    isLoading.set(false)
                    _state.value = _state.value.copy(
                        status = AdRewardedStatus.FAILED,
                        errorMessageHi = "वीडियो विज्ञापन लोड नहीं हो सका।",
                        errorMessageEn = err.message ?: "Rewarded load error"
                    )
                }
            }
            true
        } catch (t: Throwable) {
            isLoading.set(false)
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "वीडियो विज्ञापन लोड नहीं हो सका।",
                errorMessageEn = t.message ?: "Rewarded load error"
            )
            false
        }
    }

    /**
     * User-initiated entry point: loads (if not ready) and shows the Rewarded Video Ad.
     * Reward is granted ONLY inside OnUserEarnedRewardListener when full video playback finishes.
     */
    fun requestAndShowOnUserAction(
        activity: Activity?,
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        adUnitId: String = AdMobConfig.activeRewardedAdUnitId(),
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = AdMobConfig.USE_LIVE_ADS,
        customLoader: ((String, (Any) -> Unit, (String) -> Unit) -> Unit)? = null,
        customShower: ((Any, onRewardEarned: (Int, String) -> Unit, onDismissed: () -> Unit, onFailed: (String) -> Unit) -> Unit)? = null
    ) {
        if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && useLiveAds && adUnitId == AdMobConfig.TEST_REWARDED_AD_UNIT_ID)) {
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "इस बिल्ड में विज्ञापन सक्रिय नहीं हैं।",
                errorMessageEn = "Ads are disabled in this build."
            )
            return
        }
        if (isShowing.get()) {
            return
        }

        if (isAdReady()) {
            showLoadedAd(activity, adsEnabled, adUnitId, isDebugBuild, customShower)
            return
        }

        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "विज्ञापन दिखाने के लिए स्क्रीन उपलब्ध नहीं है।",
                errorMessageEn = "Screen unavailable to show video ad."
            )
            return
        }

        if (customLoader != null) {
            val started = preload(activity, adsEnabled, adUnitId, isDebugBuild, useLiveAds, customLoader)
            if (started && isAdReady()) {
                showLoadedAd(activity, adsEnabled, adUnitId, isDebugBuild, customShower)
            }
            return
        }

        if (!isLoading.compareAndSet(false, true)) {
            return
        }

        val appContext = activity.applicationContext ?: activity
        AdMobInitializer.initializeOnce(appContext, adsEnabled = adsEnabled)
        val attempts = loadAttempts.incrementAndGet()
        _state.value = _state.value.copy(
            status = AdRewardedStatus.LOADING,
            errorMessageHi = "",
            errorMessageEn = "",
            loadAttempts = attempts
        )

        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            isLoading.set(false)
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "वीडियो विज्ञापन अभी उपलब्ध नहीं है।",
                errorMessageEn = "Rewarded video unavailable in test runtime."
            )
            return
        }

        runOnMainThread {
            runCatching {
                RewardedAd.load(
                    appContext,
                    adUnitId,
                    AdRequest.Builder().build(),
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(ad: RewardedAd) {
                            loadedRewardedAd = ad
                            isLoading.set(false)
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                showLoadedAd(activity, adsEnabled, adUnitId, isDebugBuild, customShower)
                            } else {
                                _state.value = _state.value.copy(status = AdRewardedStatus.READY)
                            }
                        }

                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            Log.w(TAG, "Rewarded load failed (${loadAdError.code}): ${loadAdError.message}")
                            loadedRewardedAd = null
                            isLoading.set(false)
                            _state.value = _state.value.copy(
                                status = AdRewardedStatus.FAILED,
                                errorMessageHi = "वीडियो विज्ञापन अभी उपलब्ध नहीं है। कृपया बाद में प्रयास करें।",
                                errorMessageEn = loadAdError.message.ifBlank { "Rewarded ad failed to load." }
                            )
                        }
                    }
                )
            }.onFailure { err ->
                isLoading.set(false)
                _state.value = _state.value.copy(
                    status = AdRewardedStatus.FAILED,
                    errorMessageHi = "वीडियो विज्ञापन लोड नहीं हो सका।",
                    errorMessageEn = err.message ?: "Rewarded load error"
                )
            }
        }
    }

    private fun showLoadedAd(
        activity: Activity?,
        adsEnabled: Boolean,
        adUnitId: String,
        isDebugBuild: Boolean,
        customShower: ((Any, (Int, String) -> Unit, () -> Unit, (String) -> Unit) -> Unit)?
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "विज्ञापन दिखाने के लिए सक्रिय स्क्रीन उपलब्ध नहीं है।",
                errorMessageEn = "No active screen available to show video ad."
            )
            return
        }
        if (!isShowing.compareAndSet(false, true)) {
            return
        }

        val customHandle = loadedCustomHandle
        val sdkAd = loadedRewardedAd
        loadedCustomHandle = null
        loadedRewardedAd = null

        val rewardEarned = AtomicBoolean(false)
        _state.value = _state.value.copy(
            status = AdRewardedStatus.SHOWING,
            errorMessageHi = "",
            errorMessageEn = ""
        )

        if (customHandle != null && customShower != null) {
            try {
                customShower(
                    customHandle,
                    { amount, type ->
                        rewardEarned.set(true)
                        _state.value = _state.value.copy(
                            status = AdRewardedStatus.REWARD_EARNED,
                            rewardCount = _state.value.rewardCount + 1,
                            lastRewardAmount = amount.coerceAtLeast(1),
                            lastRewardType = type.ifBlank { "GauSevaSupport" }
                        )
                    },
                    {
                        isShowing.set(false)
                        if (!rewardEarned.get()) {
                            _state.value = _state.value.copy(
                                status = AdRewardedStatus.DISMISSED_EARLY
                            )
                        }
                    },
                    { err ->
                        isShowing.set(false)
                        _state.value = _state.value.copy(
                            status = AdRewardedStatus.FAILED,
                            errorMessageHi = "वीडियो विज्ञापन दिखाने में समस्या आई।",
                            errorMessageEn = err.ifBlank { "Rewarded ad failed to show." }
                        )
                    }
                )
            } catch (t: Throwable) {
                isShowing.set(false)
                _state.value = _state.value.copy(
                    status = AdRewardedStatus.FAILED,
                    errorMessageHi = "वीडियो विज्ञापन दिखाने में समस्या आई।",
                    errorMessageEn = t.message ?: "Rewarded show failed."
                )
            }
            return
        }

        if (sdkAd == null) {
            isShowing.set(false)
            _state.value = _state.value.copy(status = AdRewardedStatus.IDLE)
            return
        }

        try {
            sdkAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    sdkAd.fullScreenContentCallback = null
                    isShowing.set(false)
                    if (!rewardEarned.get()) {
                        _state.value = _state.value.copy(
                            status = AdRewardedStatus.DISMISSED_EARLY
                        )
                    }
                }

                override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                    Log.w(TAG, "Rewarded ad failed to show (${adError.code}): ${adError.message}")
                    sdkAd.fullScreenContentCallback = null
                    isShowing.set(false)
                    _state.value = _state.value.copy(
                        status = AdRewardedStatus.FAILED,
                        errorMessageHi = "वीडियो विज्ञापन दिखाने में समस्या आई। कृपया पुनः प्रयास करें।",
                        errorMessageEn = adError.message.ifBlank { "Rewarded ad failed to show." }
                    )
                }
            }
            sdkAd.show(activity) { rewardItem ->
                rewardEarned.set(true)
                _state.value = _state.value.copy(
                    status = AdRewardedStatus.REWARD_EARNED,
                    rewardCount = _state.value.rewardCount + 1,
                    lastRewardAmount = rewardItem.amount.coerceAtLeast(1),
                    lastRewardType = rewardItem.type.ifBlank { "GauSevaSupport" }
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "RewardedAd.show threw safely", t)
            sdkAd.fullScreenContentCallback = null
            isShowing.set(false)
            _state.value = _state.value.copy(
                status = AdRewardedStatus.FAILED,
                errorMessageHi = "वीडियो विज्ञापन दिखाने में समस्या आई।",
                errorMessageEn = t.message ?: "Rewarded show error"
            )
        }
    }

    internal fun resetForTesting() {
        loadedRewardedAd = null
        loadedCustomHandle = null
        isLoading.set(false)
        isShowing.set(false)
        loadAttempts.set(0)
        _state.value = AdRewardedUiState()
    }
}
