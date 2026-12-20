package com.example.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.google.android.gms.ads.MobileAds
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized AdMob configuration keeping Test and Live Ad Unit IDs separated.
 *
 * - Debug builds use official Google Test IDs while USE_LIVE_ADS = false.
 * - Release builds disable ads completely unless USE_LIVE_ADS = true AND valid non-test
 *   LIVE_APP_ID + LIVE_BANNER_AD_UNIT_ID are explicitly configured.
 */
object AdMobConfig {
    // Keep false until testing is complete and the user explicitly approves Production Ads.
    const val USE_LIVE_ADS: Boolean = false

    const val EXPECTED_PACKAGE_NAME: String = "com.aistudio.gosalasamiti.jbgsxk"

    // Official Google Mobile Ads Test IDs (Debug builds ONLY)
    const val TEST_APP_ID: String = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_AD_UNIT_ID: String = "ca-app-pub-3940256099942544/6300978111"
    const val TEST_INTERSTITIAL_AD_UNIT_ID: String = "ca-app-pub-3940256099942544/1033173712"
    const val TEST_REWARDED_AD_UNIT_ID: String = "ca-app-pub-3940256099942544/5224354917"

    // Production Live AdMob IDs (kept strictly separate from Test IDs; inactive while USE_LIVE_ADS = false)
    const val LIVE_APP_ID: String = "ca-app-pub-469597983896317~8127562449"
    const val LIVE_BANNER_AD_UNIT_ID: String = "ca-app-pub-469597983896317/4627301139"
    const val LIVE_INTERSTITIAL_AD_UNIT_ID: String = "ca-app-pub-469597983896317/9902730424"
    const val LIVE_REWARDED_AD_UNIT_ID: String = "ca-app-pub-469597983896317/6330316927"

    private val VALID_APP_ID_REGEX = Regex("^ca-app-pub-\\d{16}~\\d{10}$")
    private val VALID_UNIT_ID_REGEX = Regex("^ca-app-pub-\\d{16}/\\d{10}$")

    fun isExpectedPackage(packageName: String): Boolean =
        packageName.trim() == EXPECTED_PACKAGE_NAME

    fun isValidLiveAppId(appId: String = LIVE_APP_ID): Boolean {
        val trimmed = appId.trim()
        return VALID_APP_ID_REGEX.matches(trimmed) && trimmed != TEST_APP_ID
    }

    private fun isValidLiveUnitId(adUnitId: String, testId: String): Boolean {
        val trimmed = adUnitId.trim()
        return VALID_UNIT_ID_REGEX.matches(trimmed) && trimmed != testId
    }

    fun isValidLiveBannerAdUnitId(adUnitId: String = LIVE_BANNER_AD_UNIT_ID): Boolean =
        isValidLiveUnitId(adUnitId, TEST_BANNER_AD_UNIT_ID)

    fun isValidLiveInterstitialAdUnitId(adUnitId: String = LIVE_INTERSTITIAL_AD_UNIT_ID): Boolean =
        isValidLiveUnitId(adUnitId, TEST_INTERSTITIAL_AD_UNIT_ID)

    fun isValidLiveRewardedAdUnitId(adUnitId: String = LIVE_REWARDED_AD_UNIT_ID): Boolean =
        isValidLiveUnitId(adUnitId, TEST_REWARDED_AD_UNIT_ID)

    fun isAdsEnabledForBuild(
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveAppId: String = LIVE_APP_ID,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID
    ): Boolean {
        // Debug builds always run official Google Test Ads.
        if (isDebugBuild) return true
        // Release builds disable ads completely until USE_LIVE_ADS = true with valid 16-digit live IDs.
        if (!useLiveAds) return false
        return isValidLiveAppId(liveAppId) &&
            isValidLiveBannerAdUnitId(liveBannerAdUnitId)
    }

    fun activeAppId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveAppId: String = LIVE_APP_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        // Debug builds MUST always use official Google Test IDs even if USE_LIVE_ADS is true.
        if (isDebugBuild) return TEST_APP_ID
        if (!useLiveAds) return ""
        val trimmedLive = liveAppId.trim()
        return if (isValidLiveAppId(trimmedLive)) trimmedLive else ""
    }

    fun activeBannerAdUnitId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        // Debug builds MUST always use official Google Test IDs even if USE_LIVE_ADS is true.
        if (isDebugBuild) return TEST_BANNER_AD_UNIT_ID
        if (!useLiveAds) return ""
        val trimmedLive = liveBannerAdUnitId.trim()
        return if (isValidLiveBannerAdUnitId(trimmedLive)) trimmedLive else ""
    }

    fun activeInterstitialAdUnitId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveInterstitialAdUnitId: String = LIVE_INTERSTITIAL_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        if (isDebugBuild) return TEST_INTERSTITIAL_AD_UNIT_ID
        if (!useLiveAds) return ""
        val trimmedLive = liveInterstitialAdUnitId.trim()
        return if (isValidLiveInterstitialAdUnitId(trimmedLive)) trimmedLive else ""
    }

    fun activeRewardedAdUnitId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveRewardedAdUnitId: String = LIVE_REWARDED_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        if (isDebugBuild) return TEST_REWARDED_AD_UNIT_ID
        if (!useLiveAds) return ""
        val trimmedLive = liveRewardedAdUnitId.trim()
        return if (isValidLiveRewardedAdUnitId(trimmedLive)) trimmedLive else ""
    }

    fun isUsingTestBanner(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): Boolean = activeBannerAdUnitId(useLiveAds, liveBannerAdUnitId, isDebugBuild) == TEST_BANNER_AD_UNIT_ID

    fun isUsingTestInterstitial(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveInterstitialAdUnitId: String = LIVE_INTERSTITIAL_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): Boolean = activeInterstitialAdUnitId(useLiveAds, liveInterstitialAdUnitId, isDebugBuild) == TEST_INTERSTITIAL_AD_UNIT_ID

    fun isUsingTestRewarded(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveRewardedAdUnitId: String = LIVE_REWARDED_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): Boolean = activeRewardedAdUnitId(useLiveAds, liveRewardedAdUnitId, isDebugBuild) == TEST_REWARDED_AD_UNIT_ID
}

/**
 * Thread-safe, one-time Mobile Ads SDK initializer.
 * Ensures MobileAds.initialize(...) runs at most once per app process when ads are enabled
 * for the active build, and never crashes if Google Play Services or WebView is unavailable.
 */
object AdMobInitializer {
    private const val TAG = "AdMobInitializer"
    private val initialized = AtomicBoolean(false)
    private val initializationAttempts = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    var isCompleted: Boolean = false
        private set

    fun isInitialized(): Boolean = initialized.get()

    fun attemptCount(): Int = initializationAttempts.get()

    /**
     * Initializes the Google Mobile Ads SDK exactly once when [adsEnabled] is true.
     * Returns true if this call triggered initialization, false if disabled, already initialized, or failed safely.
     */
    fun initializeOnce(
        context: Context,
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        initializerBlock: ((Context) -> Unit)? = null
    ): Boolean {
        if (!adsEnabled) {
            return false
        }
        if (!initialized.compareAndSet(false, true)) {
            return false
        }
        initializationAttempts.incrementAndGet()
        return try {
            val appContext = context.applicationContext ?: context
            if (initializerBlock != null) {
                initializerBlock(appContext)
                isCompleted = true
                true
            } else if (isRobolectricEnvironment()) {
                // Skip native GMS/WebView init in JVM Robolectric runs cleanly
                isCompleted = false
                true
            } else {
                MobileAds.initialize(appContext) {
                    isCompleted = true
                }
                true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "AdMob SDK initialization failed safely without crash", t)
            isCompleted = false
            false
        }
    }

    private fun isRobolectricEnvironment(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    internal fun resetForTesting() {
        initialized.set(false)
        initializationAttempts.set(0)
        isCompleted = false
    }
}
