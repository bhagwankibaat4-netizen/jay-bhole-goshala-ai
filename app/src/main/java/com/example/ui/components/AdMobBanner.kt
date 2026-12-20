package com.example.ui.components

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.core.AdMobConfig
import com.example.core.AdMobConsentManager
import com.example.core.AdMobInitializer
import com.example.core.AdMobRewardedManager
import com.example.core.AdRewardedStatus
import com.example.core.AdRewardedUiState
import com.example.core.AppLanguage
import com.example.core.findHostActivity
import com.example.core.str
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.Saffron
import com.example.ui.theme.SoftGoldTint
import com.example.ui.theme.SoftGreenTint
import com.example.ui.theme.SoftRedTint
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import java.util.concurrent.atomic.AtomicBoolean

enum class AdBannerLoadState {
    LOADING,
    LOADED,
    FAILED
}

/**
 * Jetpack Compose compatible Google AdMob Banner Ad component.
 *
 * - Uses AdMobConfig.activeBannerAdUnitId(), which is disabled ("") in Release builds while
 *   USE_LIVE_ADS = false or live IDs are not configured.
 * - Wraps AdView creation, loading, and lifecycle calls safely so missing Play Services,
 *   offline errors, or ad load failures never crash the app.
 * - Guards against duplicate AdMob initialization, duplicate loadAd() calls, and double destroy().
 * - Collapses cleanly when ads are disabled or fail to load.
 */
@Composable
fun AdMobBanner(
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobConfig.activeBannerAdUnitId(),
    testTag: String = "admob_banner_container"
) {
    val canRequestAds by AdMobConsentManager.canRequestAds.collectAsStateWithLifecycle()
    val consentSatisfied = BuildConfig.DEBUG || !AdMobConfig.USE_LIVE_ADS || canRequestAds
    AdMobBannerHost(
        modifier = modifier,
        adUnitId = adUnitId,
        adsEnabled = AdMobConfig.isAdsEnabledForBuild() && consentSatisfied,
        testTag = testTag
    )
}

@Composable
internal fun AdMobBannerHost(
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobConfig.activeBannerAdUnitId(),
    testTag: String = "admob_banner_container",
    adsEnabled: Boolean = AdMobConfig.isAdsEnabledForBuild(),
    isDebugBuild: Boolean = BuildConfig.DEBUG,
    useLiveAds: Boolean = AdMobConfig.USE_LIVE_ADS,
    onLoadStateChange: (AdBannerLoadState) -> Unit = {},
    bannerViewFactory: ((Context, String, Int, () -> Unit, () -> Unit) -> View?)? = null
) {
    val isPreview = LocalInspectionMode.current

    if (isPreview) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "AdMob Banner Preview",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && useLiveAds && adUnitId == AdMobConfig.TEST_BANNER_AD_UNIT_ID)) {
        return
    }

    val bannerDescription = stringResource(id = R.string.admob_banner_content_description)
    var loadState by remember(adUnitId, testTag) { mutableStateOf(AdBannerLoadState.LOADING) }
    var activeAdView by remember(adUnitId, testTag) { mutableStateOf<AdView?>(null) }
    val hasRequestedFactory = remember(adUnitId, testTag) { AtomicBoolean(false) }
    val hasDestroyedView = remember(adUnitId, testTag) { AtomicBoolean(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    fun destroyBannerOnce(view: AdView?) {
        if (view != null && hasDestroyedView.compareAndSet(false, true)) {
            runCatching { view.destroy() }
            if (activeAdView === view) {
                activeAdView = null
            }
        }
    }

    DisposableEffect(lifecycleOwner, activeAdView) {
        val observer = LifecycleEventObserver { _, event ->
            val currentView = activeAdView ?: return@LifecycleEventObserver
            if (hasDestroyedView.get()) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { currentView.resume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { currentView.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(adUnitId, testTag) {
        onDispose {
            destroyBannerOnce(activeAdView)
        }
    }

    if (loadState == AdBannerLoadState.FAILED) {
        // Collapse completely when an ad fails to load so the UI remains clean with zero crash
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .semantics { contentDescription = bannerDescription }
            .testTag(testTag)
    ) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            val widthDp = maxWidth.value.toInt().coerceAtLeast(320)

            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    val existing = activeAdView
                    if (existing != null && !hasDestroyedView.get()) {
                        return@AndroidView existing
                    }
                    if (!hasRequestedFactory.compareAndSet(false, true)) {
                        return@AndroidView activeAdView ?: android.widget.Space(ctx)
                    }
                    // Ensure SDK initialization ran once even if navigated directly to a banner screen
                    AdMobInitializer.initializeOnce(ctx.applicationContext ?: ctx, adsEnabled = adsEnabled)
                    val onLoaded = {
                        loadState = AdBannerLoadState.LOADED
                        onLoadStateChange(AdBannerLoadState.LOADED)
                    }
                    val onFailed = {
                        loadState = AdBannerLoadState.FAILED
                        onLoadStateChange(AdBannerLoadState.FAILED)
                    }
                    onLoadStateChange(AdBannerLoadState.LOADING)
                    val createdView = if (bannerViewFactory != null) {
                        runCatching {
                            bannerViewFactory(ctx, adUnitId, widthDp, onLoaded, onFailed)
                        }.getOrNull()
                    } else {
                        createSafeBannerAdView(
                            context = ctx,
                            adUnitId = adUnitId,
                            adWidthDp = widthDp,
                            onLoaded = onLoaded,
                            onFailed = onFailed
                        )
                    }
                    if (createdView is AdView) {
                        activeAdView = createdView
                    }
                    createdView ?: android.widget.Space(ctx).also {
                        loadState = AdBannerLoadState.FAILED
                        onLoadStateChange(AdBannerLoadState.FAILED)
                    }
                },
                update = { /* Never reload AdView on Compose recomposition */ },
                onRelease = { view ->
                    destroyBannerOnce(view as? AdView)
                }
            )
        }
    }
}

private fun createSafeBannerAdView(
    context: Context,
    adUnitId: String,
    adWidthDp: Int,
    onLoaded: () -> Unit,
    onFailed: () -> Unit
): AdView? {
    if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
        // Under JVM Robolectric without GMS native/WebView runtime, degrade gracefully without throwing
        onFailed()
        return null
    }
    return try {
        val adSize = runCatching {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, adWidthDp)
        }.getOrElse { AdSize.BANNER }

        val adLoadDispatched = AtomicBoolean(false)
        AdView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setAdSize(adSize)
            this.adUnitId = adUnitId
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    onLoaded()
                }

                override fun onAdFailedToLoad(adError: LoadAdError) {
                    Log.w("AdMobBanner", "Banner ad failed to load (${adError.code}): ${adError.message}")
                    onFailed()
                }
            }
            if (adLoadDispatched.compareAndSet(false, true)) {
                loadAd(AdRequest.Builder().build())
            }
        }
    } catch (t: Throwable) {
        Log.w("AdMobBanner", "Banner AdView initialization failed safely without crash", t)
        onFailed()
        null
    }
}

/**
 * Voluntary Rewarded Video Ad support card shown ONLY on Home Dashboard.
 * - Strictly user-initiated (never auto-plays).
 * - Grants गौ-सेवा सहयोग सम्मान (reward badge) ONLY after full video completion.
 */
@Composable
fun VoluntaryRewardedAdCard(
    language: AppLanguage,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val rewardedState by AdMobRewardedManager.state.collectAsStateWithLifecycle()
    val canRequestAds by AdMobConsentManager.canRequestAds.collectAsStateWithLifecycle()
    val consentSatisfied = BuildConfig.DEBUG || !AdMobConfig.USE_LIVE_ADS || canRequestAds
    val adsEnabled = AdMobConfig.isAdsEnabledForBuild() && consentSatisfied
    val adUnitId = AdMobConfig.activeRewardedAdUnitId()

    VoluntaryRewardedAdCardHost(
        language = language,
        state = rewardedState,
        adsEnabled = adsEnabled && adUnitId.isNotBlank(),
        onWatchVideoClick = {
            AdMobRewardedManager.requestAndShowOnUserAction(
                activity = context.findHostActivity(),
                adsEnabled = adsEnabled,
                adUnitId = adUnitId
            )
        },
        modifier = modifier
    )
}

@Composable
internal fun VoluntaryRewardedAdCardHost(
    language: AppLanguage,
    state: AdRewardedUiState,
    adsEnabled: Boolean,
    onWatchVideoClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!adsEnabled) return

    val isLoadingOrShowing = state.status == AdRewardedStatus.LOADING || state.status == AdRewardedStatus.SHOWING

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rewarded_ad_voluntary_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, Saffron.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VolunteerActivism,
                    contentDescription = null,
                    tint = Saffron,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = str(
                        language,
                        "स्वेच्छा से गौ-सेवा वीडियो सहयोग (वैकल्पिक)",
                        "Voluntary Gau Seva Video Support (Optional)"
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = ForestGreen,
                    modifier = Modifier.weight(1f)
                )
                if (state.rewardCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoftGoldTint,
                        modifier = Modifier.testTag("rewarded_ad_badge_count")
                    ) {
                        Text(
                            text = str(
                                language,
                                "सहयोग: ${state.rewardCount}",
                                "Earned: ${state.rewardCount}"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = ForestGreen,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Text(
                text = str(
                    language,
                    "बिना दान किए भी आप पूरा वीडियो विज्ञापन देखकर गौशाला की सेवा में सहयोग कर सकते हैं। सम्मान तभी मिलेगा जब वीडियो पूरा देखा जाए।",
                    "Support the goshala voluntarily by watching a short video ad. Reward is granted only after watching the full video."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when (state.status) {
                AdRewardedStatus.REWARD_EARNED -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoftGreenTint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rewarded_ad_success_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = ForestGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = str(
                                    language,
                                    "धन्यवाद! पूरा वीडियो देखने पर गौ-सेवा सम्मान प्राप्त हुआ (+${state.lastRewardAmount.coerceAtLeast(1)})।",
                                    "Thank you! Full video completed — Gau Seva reward earned (+${state.lastRewardAmount.coerceAtLeast(1)})."
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ForestGreen
                            )
                        }
                    }
                }
                AdRewardedStatus.DISMISSED_EARLY -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoftGoldTint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rewarded_ad_dismissed_banner")
                    ) {
                        Text(
                            text = str(
                                language,
                                "वीडियो बीच में बंद कर दिया गया — सम्मान प्राप्त करने के लिए पूरा वीडियो देखना आवश्यक है।",
                                "Video closed early — watch the complete video to earn the Gau Seva reward."
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                AdRewardedStatus.FAILED -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoftRedTint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rewarded_ad_error_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = str(
                                    language,
                                    state.errorMessageHi.ifBlank { "वीडियो विज्ञापन अभी उपलब्ध नहीं है।" },
                                    state.errorMessageEn.ifBlank { "Rewarded video is unavailable right now." }
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                else -> Unit
            }

            Button(
                onClick = onWatchVideoClick,
                enabled = !isLoadingOrShowing,
                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rewarded_ad_watch_button")
            ) {
                if (isLoadingOrShowing) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = str(language, "वीडियो लोड हो रहा है...", "Loading video ad..."),
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = str(
                            language,
                            "स्वेच्छा से वीडियो विज्ञापन देखें",
                            "Watch Voluntary Video Ad"
                        ),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
