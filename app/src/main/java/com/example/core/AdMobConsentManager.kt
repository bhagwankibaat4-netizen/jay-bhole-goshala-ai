package com.example.core

import android.app.Activity
import android.os.Build
import android.util.Log
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight Google User Messaging Platform (UMP) consent wrapper for AdMob.
 *
 * - Safe no-op in Robolectric JVM tests and when ads are disabled.
 * - Fails safely without crashing if Play Services or network is unavailable.
 * - Gates live ad requests behind [canRequestAds].
 */
object AdMobConsentManager {
    private const val TAG = "AdMobConsentManager"
    private val consentFlowStarted = AtomicBoolean(false)

    private val _canRequestAds = MutableStateFlow(false)
    val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

    fun isConsentFlowStarted(): Boolean = consentFlowStarted.get()

    fun requestConsentIfNeeded(
        activity: Activity?,
        adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
        isDebugBuild: Boolean = com.example.BuildConfig.DEBUG,
        onComplete: (canRequest: Boolean) -> Unit = {}
    ) {
        if (!adsEnabled) {
            _canRequestAds.value = false
            onComplete(false)
            return
        }
        // Debug builds use official Google Test Ads and should not block on production UMP forms.
        if (isDebugBuild) {
            _canRequestAds.value = true
            onComplete(true)
            return
        }
        if (isRobolectricEnvironment() || activity == null || activity.isFinishing || activity.isDestroyed) {
            _canRequestAds.value = false
            onComplete(false)
            return
        }
        if (!consentFlowStarted.compareAndSet(false, true)) {
            onComplete(_canRequestAds.value)
            return
        }

        try {
            val consentInfo: ConsentInformation = UserMessagingPlatform.getConsentInformation(activity)
            val params = ConsentRequestParameters.Builder().build()
            consentInfo.requestConsentInfoUpdate(
                activity,
                params,
                {
                    if (activity.isFinishing || activity.isDestroyed) {
                        val allowed = consentInfo.canRequestAds()
                        _canRequestAds.value = allowed
                        onComplete(allowed)
                        return@requestConsentInfoUpdate
                    }
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                        if (formError != null) {
                            Log.w(TAG, "UMP consent form warning (${formError.errorCode}): ${formError.message}")
                        }
                        val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                        _canRequestAds.value = allowed
                        onComplete(allowed)
                    }
                },
                { requestError ->
                    Log.w(TAG, "UMP consent info update failed (${requestError.errorCode}): ${requestError.message}")
                    val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                    _canRequestAds.value = allowed
                    consentFlowStarted.set(false)
                    onComplete(allowed)
                }
            )
        } catch (t: Throwable) {
            Log.w(TAG, "UMP consent flow failed safely without crash", t)
            _canRequestAds.value = false
            consentFlowStarted.set(false)
            onComplete(false)
        }
    }

    private fun isRobolectricEnvironment(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

    internal fun resetForTesting(canRequest: Boolean = false) {
        consentFlowStarted.set(false)
        _canRequestAds.value = canRequest
    }
}
