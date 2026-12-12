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
    const val USE_LIVE_ADS: Boolean = false

    // Official Google Mobile Ads Test IDs (Debug-only fallback)
    const val TEST_APP_ID: String = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_AD_UNIT_ID: String = "ca-app-pub-3940256099942544/6300978111"

    // Production Live AdMob IDs (kept separate from Test IDs)
    const val LIVE_APP_ID: String = ""
    const val LIVE_BANNER_AD_UNIT_ID: String = ""

    fun isValidLiveAppId(appId: String = LIVE_APP_ID): Boolean {
        val trimmed = appId.trim()
        return trimmed.startsWith("ca-app-pub-") &&
            trimmed.contains("~") &&
            trimmed != TEST_APP_ID
    }

    fun isValidLiveBannerAdUnitId(adUnitId: String = LIVE_BANNER_AD_UNIT_ID): Boolean {
        val trimmed = adUnitId.trim()
        return trimmed.startsWith("ca-app-pub-") &&
            trimmed.contains("/") &&
            trimmed != TEST_BANNER_AD_UNIT_ID
    }

    fun isAdsEnabledForBuild(
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveAppId: String = LIVE_APP_ID,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID
    ): Boolean {
        if (isDebugBuild) return true
        return useLiveAds &&
            isValidLiveAppId(liveAppId) &&
            isValidLiveBannerAdUnitId(liveBannerAdUnitId)
    }

    fun activeAppId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveAppId: String = LIVE_APP_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        val trimmedLive = liveAppId.trim()
        return when {
            useLiveAds && isValidLiveAppId(trimmedLive) -> trimmedLive
            isDebugBuild -> TEST_APP_ID
            else -> ""
        }
    }

    fun activeBannerAdUnitId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        val trimmedLive = liveBannerAdUnitId.trim()
        return when {
            useLiveAds && isValidLiveBannerAdUnitId(trimmedLive) -> trimmedLive
            isDebugBuild -> TEST_BANNER_AD_UNIT_ID
            else -> ""
        }
    }

    fun isUsingTestBanner(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): Boolean = activeBannerAdUnitId(useLiveAds, liveBannerAdUnitId, isDebugBuild) == TEST_BANNER_AD_UNIT_ID
}

/**
 * Thread-safe, one-time Mobile Ads SDK initializer.
 * Ensures MobileAds.initialize(...) runs at most once per app process when ads are enabled
 * for the active build, and never crashes if Google Play Services or WebView is unavailable.
 */
object AdMobInitializer {
    private const val TAG = "AdMobInitializer"
    private val initialized = AtomicBoolean(false)

    @Volatile
    var isCompleted: Boolean = false
        private set

    fun isInitialized(): Boolean = initialized.get()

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
        isCompleted = false
    }
}
