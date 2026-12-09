package com.example.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.android.gms.ads.MobileAds
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized AdMob configuration keeping Test and Live Ad Unit IDs separated.
 *
 * Initially USE_LIVE_ADS is false so only Google's official Test Banner Ad Unit ID is used.
 * Before publishing to production:
 * 1. Update @string/admob_app_id in res/values/strings.xml with your AdMob App ID.
 * 2. Set LIVE_APP_ID and LIVE_BANNER_AD_UNIT_ID below.
 * 3. Set USE_LIVE_ADS = true.
 */
object AdMobConfig {
    const val USE_LIVE_ADS: Boolean = false

    // Official Google Mobile Ads Test IDs
    const val TEST_APP_ID: String = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER_AD_UNIT_ID: String = "ca-app-pub-3940256099942544/6300978111"

    // Production Live AdMob IDs (kept separate from Test IDs)
    const val LIVE_APP_ID: String = ""
    const val LIVE_BANNER_AD_UNIT_ID: String = ""

    fun activeAppId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveAppId: String = LIVE_APP_ID
    ): String {
        val trimmedLive = liveAppId.trim()
        return if (useLiveAds && trimmedLive.startsWith("ca-app-pub-") && trimmedLive.contains("~")) {
            trimmedLive
        } else {
            TEST_APP_ID
        }
    }

    fun activeBannerAdUnitId(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID
    ): String {
        val trimmedLive = liveBannerAdUnitId.trim()
        return if (useLiveAds && trimmedLive.startsWith("ca-app-pub-") && trimmedLive.contains("/")) {
            trimmedLive
        } else {
            TEST_BANNER_AD_UNIT_ID
        }
    }

    fun isUsingTestBanner(
        useLiveAds: Boolean = USE_LIVE_ADS,
        liveBannerAdUnitId: String = LIVE_BANNER_AD_UNIT_ID
    ): Boolean = activeBannerAdUnitId(useLiveAds, liveBannerAdUnitId) == TEST_BANNER_AD_UNIT_ID
}

/**
 * Thread-safe, one-time Mobile Ads SDK initializer.
 * Ensures MobileAds.initialize(...) runs at most once per app process and never crashes
 * if Google Play Services or WebView is unavailable.
 */
object AdMobInitializer {
    private const val TAG = "AdMobInitializer"
    private val initialized = AtomicBoolean(false)

    @Volatile
    var isCompleted: Boolean = false
        private set

    fun isInitialized(): Boolean = initialized.get()

    /**
     * Initializes the Google Mobile Ads SDK exactly once.
     * Returns true if this call triggered initialization, false if already initialized or failed safely.
     */
    fun initializeOnce(
        context: Context,
        initializerBlock: ((Context) -> Unit)? = null
    ): Boolean {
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
