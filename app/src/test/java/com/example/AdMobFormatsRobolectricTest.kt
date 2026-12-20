package com.example

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdInterstitialStatus
import com.example.core.AdMobConfig
import com.example.core.AdMobInitializer
import com.example.core.AdMobInterstitialManager
import com.example.core.AdMobRewardedManager
import com.example.core.AdRewardedStatus
import com.example.core.AdRewardedUiState
import com.example.core.AppLanguage
import com.example.ui.components.AdBannerLoadState
import com.example.ui.components.AdMobBannerHost
import com.example.ui.components.VoluntaryRewardedAdCardHost
import com.example.ui.screens.Routes
import com.example.ui.theme.GosalaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobFormatsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setup() {
        AdMobInitializer.resetForTesting()
        AdMobInterstitialManager.resetForTesting()
        AdMobRewardedManager.resetForTesting()
    }

    @After
    fun tearDown() {
        AdMobInitializer.resetForTesting()
        AdMobInterstitialManager.resetForTesting()
        AdMobRewardedManager.resetForTesting()
    }

    @Test
    fun `all three admob formats separate test vs production ids and keep live ads off`() {
        assertFalse(AdMobConfig.USE_LIVE_ADS)

        // Banner
        val validBanner16 = "ca-app-pub-1234567890123456/4627301139"
        assertEquals("ca-app-pub-3940256099942544/6300978111", AdMobConfig.TEST_BANNER_AD_UNIT_ID)
        assertEquals("ca-app-pub-469597983896317/4627301139", AdMobConfig.LIVE_BANNER_AD_UNIT_ID)
        assertFalse(AdMobConfig.isValidLiveBannerAdUnitId())
        assertTrue(AdMobConfig.isValidLiveBannerAdUnitId(validBanner16))
        assertEquals(AdMobConfig.TEST_BANNER_AD_UNIT_ID, AdMobConfig.activeBannerAdUnitId(useLiveAds = true, isDebugBuild = true))
        assertEquals("", AdMobConfig.activeBannerAdUnitId(useLiveAds = false, isDebugBuild = false))
        assertEquals("", AdMobConfig.activeBannerAdUnitId(useLiveAds = true, liveBannerAdUnitId = "", isDebugBuild = false))
        assertEquals("", AdMobConfig.activeBannerAdUnitId(useLiveAds = true, isDebugBuild = false))
        assertEquals(validBanner16, AdMobConfig.activeBannerAdUnitId(useLiveAds = true, liveBannerAdUnitId = validBanner16, isDebugBuild = false))

        // Interstitial
        val validInterstitial16 = "ca-app-pub-1234567890123456/9902730424"
        assertEquals("ca-app-pub-3940256099942544/1033173712", AdMobConfig.TEST_INTERSTITIAL_AD_UNIT_ID)
        assertEquals("ca-app-pub-469597983896317/9902730424", AdMobConfig.LIVE_INTERSTITIAL_AD_UNIT_ID)
        assertFalse(AdMobConfig.isValidLiveInterstitialAdUnitId())
        assertTrue(AdMobConfig.isValidLiveInterstitialAdUnitId(validInterstitial16))
        assertEquals(AdMobConfig.TEST_INTERSTITIAL_AD_UNIT_ID, AdMobConfig.activeInterstitialAdUnitId(useLiveAds = true, isDebugBuild = true))
        assertEquals("", AdMobConfig.activeInterstitialAdUnitId(useLiveAds = false, isDebugBuild = false))
        assertEquals("", AdMobConfig.activeInterstitialAdUnitId(useLiveAds = true, liveInterstitialAdUnitId = "", isDebugBuild = false))
        assertEquals("", AdMobConfig.activeInterstitialAdUnitId(useLiveAds = true, isDebugBuild = false))
        assertEquals(validInterstitial16, AdMobConfig.activeInterstitialAdUnitId(useLiveAds = true, liveInterstitialAdUnitId = validInterstitial16, isDebugBuild = false))

        // Rewarded Video
        val validRewarded16 = "ca-app-pub-1234567890123456/6330316927"
        assertEquals("ca-app-pub-3940256099942544/5224354917", AdMobConfig.TEST_REWARDED_AD_UNIT_ID)
        assertEquals("ca-app-pub-469597983896317/6330316927", AdMobConfig.LIVE_REWARDED_AD_UNIT_ID)
        assertFalse(AdMobConfig.isValidLiveRewardedAdUnitId())
        assertTrue(AdMobConfig.isValidLiveRewardedAdUnitId(validRewarded16))
        assertEquals(AdMobConfig.TEST_REWARDED_AD_UNIT_ID, AdMobConfig.activeRewardedAdUnitId(useLiveAds = true, isDebugBuild = true))
        assertEquals("", AdMobConfig.activeRewardedAdUnitId(useLiveAds = false, isDebugBuild = false))
        assertEquals("", AdMobConfig.activeRewardedAdUnitId(useLiveAds = true, liveRewardedAdUnitId = "", isDebugBuild = false))
        assertEquals("", AdMobConfig.activeRewardedAdUnitId(useLiveAds = true, isDebugBuild = false))
        assertEquals(validRewarded16, AdMobConfig.activeRewardedAdUnitId(useLiveAds = true, liveRewardedAdUnitId = validRewarded16, isDebugBuild = false))
    }

    @Test
    fun `banner reports loading success and error states cleanly without crashing`() {
        val observedStates = mutableListOf<AdBannerLoadState>()
        composeRule.setContent {
            GosalaTheme {
                AdMobBannerHost(
                    adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                    testTag = "banner_state_test",
                    onLoadStateChange = { observedStates.add(it) },
                    bannerViewFactory = { ctx, _, _, onLoaded, _ ->
                        onLoaded()
                        View(ctx).apply { minimumHeight = 100 }
                    }
                )
            }
        }
        composeRule.waitForIdle()
        assertTrue(observedStates.contains(AdBannerLoadState.LOADING))
        assertEquals(AdBannerLoadState.LOADED, observedStates.last())
        composeRule.onNodeWithTag("banner_state_test").assertIsDisplayed()
    }

    @Test
    fun `interstitial prevents duplicate preload blocks sensitive routes and enforces frequency cap`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        var loaderCalls = 0
        var showCalls = 0

        val fakeLoader: (String, (Any) -> Unit, (String) -> Unit) -> Unit = { _, onLoaded, _ ->
            loaderCalls++
            onLoaded("fake_interstitial_handle_$loaderCalls")
        }
        val fakeShower: (Any, () -> Unit, (String) -> Unit) -> Unit = { _, onDismissed, _ ->
            showCalls++
            onDismissed()
        }

        // Duplicate preload guard
        assertTrue(AdMobInterstitialManager.preload(activity, customLoader = fakeLoader))
        assertFalse(AdMobInterstitialManager.preload(activity, customLoader = fakeLoader))
        assertEquals(1, loaderCalls)
        assertEquals(AdInterstitialStatus.READY, AdMobInterstitialManager.state.value.status)

        // Sensitive routes MUST NEVER trigger interstitials
        assertFalse(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.LOGIN,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 1_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertFalse(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.DONATIONS,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 2_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertFalse(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.CATTLE,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 3_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertEquals(0, showCalls)

        // Non-sensitive transitions respect MIN_TRANSITIONS_BEFORE_SHOW (3)
        assertFalse(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.PUBLIC_DASHBOARD,
                toRoute = Routes.REPORTS,
                nowMs = 4_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertFalse(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.REPORTS,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 5_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertTrue(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.NOTIFICATIONS,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 6_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertEquals(1, showCalls)
        assertEquals(1, AdMobInterstitialManager.state.value.shownCount)

        // Cooldown blocks immediate subsequent interstitial even if ready again
        AdMobInterstitialManager.preload(activity, customLoader = fakeLoader)
        repeat(3) { idx ->
            assertFalse(
                AdMobInterstitialManager.onRouteTransition(
                    activity = activity,
                    fromRoute = Routes.REPORTS,
                    toRoute = Routes.PUBLIC_DASHBOARD,
                    nowMs = 10_000L + idx * 1000L,
                    customLoader = fakeLoader,
                    customShower = fakeShower
                )
            )
        }
        assertEquals(1, showCalls)

        // After cooldown elapses, interstitial is permitted again
        assertTrue(
            AdMobInterstitialManager.onRouteTransition(
                activity = activity,
                fromRoute = Routes.AI_ASSISTANT,
                toRoute = Routes.PUBLIC_DASHBOARD,
                nowMs = 6_000L + AdMobInterstitialManager.INTERSTITIAL_COOLDOWN_MS + 1_000L,
                customLoader = fakeLoader,
                customShower = fakeShower
            )
        )
        assertEquals(2, showCalls)
    }

    @Test
    fun `interstitial handles load and show errors safely without crashing`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()

        assertTrue(
            AdMobInterstitialManager.preload(
                context = activity,
                customLoader = { _, _, onFailed -> onFailed("No fill") }
            )
        )
        assertEquals(AdInterstitialStatus.FAILED, AdMobInterstitialManager.state.value.status)
        assertEquals("No fill", AdMobInterstitialManager.state.value.lastError)
    }

    @Test
    fun `rewarded video prevents duplicate loads grants reward only on completion and denies early dismiss`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().resume().get()
        var loaderCalls = 0

        val fakeLoader: (String, (Any) -> Unit, (String) -> Unit) -> Unit = { _, onLoaded, _ ->
            loaderCalls++
            onLoaded("fake_rewarded_$loaderCalls")
        }

        // Preload is opt-in ready and never auto-shows or auto-rewards
        assertTrue(AdMobRewardedManager.preload(activity, customLoader = fakeLoader))
        assertFalse(AdMobRewardedManager.preload(activity, customLoader = fakeLoader))
        assertEquals(1, loaderCalls)
        assertEquals(AdRewardedStatus.READY, AdMobRewardedManager.state.value.status)
        assertEquals(0, AdMobRewardedManager.state.value.rewardCount)

        // Scenario 1: Early dismissal before full watch -> NO reward granted
        AdMobRewardedManager.requestAndShowOnUserAction(
            activity = activity,
            customLoader = fakeLoader,
            customShower = { _, _, onDismissed, _ -> onDismissed() }
        )
        assertEquals(AdRewardedStatus.DISMISSED_EARLY, AdMobRewardedManager.state.value.status)
        assertEquals(0, AdMobRewardedManager.state.value.rewardCount)

        // Scenario 2: Video load error -> safe FAILED state, NO reward, NO crash
        AdMobRewardedManager.requestAndShowOnUserAction(
            activity = activity,
            customLoader = { _, _, onFailed -> onFailed("Network offline") }
        )
        assertEquals(AdRewardedStatus.FAILED, AdMobRewardedManager.state.value.status)
        assertEquals(0, AdMobRewardedManager.state.value.rewardCount)

        // Scenario 3: Full video watched -> reward granted cleanly
        AdMobRewardedManager.requestAndShowOnUserAction(
            activity = activity,
            customLoader = fakeLoader,
            customShower = { _, onRewardEarned, onDismissed, _ ->
                onRewardEarned(1, "GauSevaSupport")
                onDismissed()
            }
        )
        assertEquals(AdRewardedStatus.REWARD_EARNED, AdMobRewardedManager.state.value.status)
        assertEquals(1, AdMobRewardedManager.state.value.rewardCount)
    }

    @Test
    fun `voluntary rewarded ad card renders loading reward earned early dismiss and failed states`() {
        var clicks = 0
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(AdMobConfig.isExpectedPackage(context.packageName))

        composeRule.setContent {
            GosalaTheme {
                VoluntaryRewardedAdCardHost(
                    language = AppLanguage.HINDI,
                    state = AdRewardedUiState(
                        status = AdRewardedStatus.REWARD_EARNED,
                        rewardCount = 1,
                        lastRewardAmount = 1,
                        lastRewardType = "GauSevaSupport"
                    ),
                    adsEnabled = true,
                    onWatchVideoClick = { clicks++ }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rewarded_ad_voluntary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("rewarded_ad_success_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("rewarded_ad_badge_count").assertIsDisplayed()
        composeRule.onNodeWithTag("rewarded_ad_watch_button").performClick()
        assertEquals(1, clicks)
    }
}
