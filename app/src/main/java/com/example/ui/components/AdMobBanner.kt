package com.example.ui.components

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.R
import com.example.core.AdMobConfig
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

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
 * - Collapses cleanly when ads are disabled or fail to load.
 */
@Composable
fun AdMobBanner(
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobConfig.activeBannerAdUnitId(),
    testTag: String = "admob_banner_container"
) {
    AdMobBannerHost(
        modifier = modifier,
        adUnitId = adUnitId,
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

    if (!adsEnabled || adUnitId.isBlank() || (!isDebugBuild && adUnitId == AdMobConfig.TEST_BANNER_AD_UNIT_ID)) {
        return
    }

    val bannerDescription = stringResource(id = R.string.admob_banner_content_description)
    var loadState by remember(adUnitId) { mutableStateOf(AdBannerLoadState.LOADING) }
    var activeAdView by remember(adUnitId) { mutableStateOf<AdView?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, activeAdView) {
        val observer = LifecycleEventObserver { _, event ->
            val currentView = activeAdView ?: return@LifecycleEventObserver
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

    DisposableEffect(adUnitId) {
        onDispose {
            runCatching { activeAdView?.destroy() }
            activeAdView = null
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
                    val onLoaded = { loadState = AdBannerLoadState.LOADED }
                    val onFailed = { loadState = AdBannerLoadState.FAILED }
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
                    }
                },
                onRelease = { view ->
                    runCatching { (view as? AdView)?.destroy() }
                    if (activeAdView === view) {
                        activeAdView = null
                    }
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
            loadAd(AdRequest.Builder().build())
        }
    } catch (t: Throwable) {
        Log.w("AdMobBanner", "Banner AdView initialization failed safely without crash", t)
        onFailed()
        null
    }
}
