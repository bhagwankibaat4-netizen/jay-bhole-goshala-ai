package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdMobConfig
import com.example.core.AdMobInitializer
import com.example.core.AppLanguage
import com.example.data.model.PublicSummary
import com.example.data.model.UserRole
import com.example.data.model.UserSession
import com.example.ui.components.AdMobBannerHost
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.StaffDashboardScreen
import com.example.ui.theme.GosalaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobBannerRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setup() {
        AdMobInitializer.resetForTesting()
    }

    @After
    fun tearDown() {
        AdMobInitializer.resetForTesting()
    }

    @Test
    fun `admob config defaults to google official test ids and separates test vs live config`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(AdMobConfig.USE_LIVE_ADS)
        assertTrue(AdMobConfig.isExpectedPackage(context.packageName))
        assertEquals("ca-app-pub-3940256099942544~3347511713", AdMobConfig.TEST_APP_ID)
        assertEquals("ca-app-pub-3940256099942544/6300978111", AdMobConfig.TEST_BANNER_AD_UNIT_ID)
        assertEquals("ca-app-pub-469597983896317~8127562449", AdMobConfig.LIVE_APP_ID)
        assertEquals("ca-app-pub-469597983896317/4627301139", AdMobConfig.LIVE_BANNER_AD_UNIT_ID)
        // Current LIVE_* constants have 15 publisher digits instead of 16, so strict validation blocks them
        assertFalse(AdMobConfig.isValidLiveAppId())
        assertFalse(AdMobConfig.isValidLiveBannerAdUnitId())
        assertEquals(AdMobConfig.TEST_BANNER_AD_UNIT_ID, AdMobConfig.activeBannerAdUnitId())
        assertTrue(AdMobConfig.isUsingTestBanner())

        // Debug builds ALWAYS force Google Test IDs even when useLiveAds = true
        assertEquals(
            AdMobConfig.TEST_APP_ID,
            AdMobConfig.activeAppId(useLiveAds = true, isDebugBuild = true)
        )
        assertEquals(
            AdMobConfig.TEST_BANNER_AD_UNIT_ID,
            AdMobConfig.activeBannerAdUnitId(useLiveAds = true, isDebugBuild = true)
        )

        // Blank, invalid, or 15-digit live ID in release safely returns ""
        assertEquals(
            "",
            AdMobConfig.activeBannerAdUnitId(useLiveAds = true, liveBannerAdUnitId = "", isDebugBuild = false)
        )
        assertEquals(
            "",
            AdMobConfig.activeBannerAdUnitId(useLiveAds = true, liveBannerAdUnitId = "invalid-id", isDebugBuild = false)
        )
        assertEquals(
            "",
            AdMobConfig.activeBannerAdUnitId(
                useLiveAds = true,
                liveBannerAdUnitId = AdMobConfig.LIVE_BANNER_AD_UNIT_ID,
                isDebugBuild = false
            )
        )

        // Valid 16-digit live ID becomes active in release ONLY when USE_LIVE_ADS = true
        val valid16DigitBannerId = "ca-app-pub-1234567890123456/0987654321"
        assertTrue(AdMobConfig.isValidLiveBannerAdUnitId(valid16DigitBannerId))
        assertEquals(
            valid16DigitBannerId,
            AdMobConfig.activeBannerAdUnitId(
                useLiveAds = true,
                liveBannerAdUnitId = valid16DigitBannerId,
                isDebugBuild = false
            )
        )
        assertFalse(
            AdMobConfig.isUsingTestBanner(
                useLiveAds = true,
                liveBannerAdUnitId = valid16DigitBannerId,
                isDebugBuild = false
            )
        )
    }

    @Test
    fun `manifest declares admob application id metadata matching string resource`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedAppId = context.getString(R.string.admob_app_id)
        assertEquals(AdMobConfig.TEST_APP_ID, expectedAppId)

        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA
        )
        val manifestAppId = appInfo.metaData?.getString("com.google.android.gms.ads.APPLICATION_ID")
        assertEquals(expectedAppId, manifestAppId)
    }

    @Test
    fun `merged manifest keeps admob ad id and opts out of adservices privacy sandbox permissions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requestedPermissions = packageInfo.requestedPermissions?.toSet().orEmpty()

        assertTrue(requestedPermissions.contains("com.google.android.gms.permission.AD_ID"))
        assertFalse(requestedPermissions.contains("android.permission.ACCESS_ADSERVICES_ATTRIBUTION"))
        assertFalse(requestedPermissions.contains("android.permission.ACCESS_ADSERVICES_TOPICS"))
        assertFalse(requestedPermissions.contains("android.permission.ACCESS_ADSERVICES_AD_ID"))
    }

    @Test
    fun `admob initializer runs exactly once across repeated calls and never crashes on error`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var initCount = 0

        val first = AdMobInitializer.initializeOnce(context) { initCount++ }
        val second = AdMobInitializer.initializeOnce(context) { initCount++ }
        val third = AdMobInitializer.initializeOnce(context) { initCount++ }

        assertTrue(first)
        assertFalse(second)
        assertFalse(third)
        assertEquals(1, initCount)
        assertEquals(1, AdMobInitializer.attemptCount())
        assertTrue(AdMobInitializer.isInitialized())
        assertTrue(AdMobInitializer.isCompleted)

        // Reset and verify throwing SDK initializer does not crash the app
        AdMobInitializer.resetForTesting()
        val failedResult = AdMobInitializer.initializeOnce(context) {
            throw IllegalStateException("Play Services missing")
        }
        assertFalse(failedResult)
        assertFalse(AdMobInitializer.isCompleted)
    }

    @Test
    fun `admob banner prevents duplicate factory loading across recompositions`() {
        var recomposeTick by mutableIntStateOf(0)
        var factoryCalls = 0
        composeRule.setContent {
            GosalaTheme {
                // Force parent recompositions while banner adUnitId stays identical
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.Text("Tick: $recomposeTick")
                    AdMobBannerHost(
                        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                        testTag = "single_load_banner",
                        bannerViewFactory = { ctx, _, _, onLoaded, _ ->
                            factoryCalls++
                            onLoaded()
                            View(ctx).apply { minimumHeight = 96 }
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        recomposeTick = 1
        composeRule.waitForIdle()
        recomposeTick = 2
        composeRule.waitForIdle()

        assertEquals(1, factoryCalls)
        composeRule.onNodeWithTag("single_load_banner").assertIsDisplayed()
    }

    @Test
    fun `admob banner stays visible when loaded and collapses cleanly when ad load fails`() {
        var simulateFailure by mutableStateOf(false)
        composeRule.setContent {
            GosalaTheme {
                if (!simulateFailure) {
                    AdMobBannerHost(
                        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                        testTag = "test_banner_host",
                        bannerViewFactory = { ctx, _, _, onLoaded, _ ->
                            onLoaded()
                            View(ctx).apply { minimumHeight = 100 }
                        }
                    )
                } else {
                    AdMobBannerHost(
                        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                        testTag = "test_banner_fail_host",
                        bannerViewFactory = { _, _, _, _, onFailed ->
                            onFailed()
                            null
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_banner_host").assertIsDisplayed()

        // Failure scenario: banner collapses cleanly without crashing
        simulateFailure = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_banner_fail_host").assertDoesNotExist()
    }

    @Test
    fun `release build disables ads when USE_LIVE_ADS is false and blocks invalid live ids`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // In release builds with USE_LIVE_ADS = false, ads are completely disabled (never ship test ads in release)
        assertFalse(AdMobConfig.isAdsEnabledForBuild(isDebugBuild = false))
        assertEquals("", AdMobConfig.activeAppId(isDebugBuild = false))
        assertEquals("", AdMobConfig.activeBannerAdUnitId(isDebugBuild = false))
        assertFalse(AdMobConfig.isUsingTestBanner(isDebugBuild = false))

        // Even if USE_LIVE_ADS = true but live IDs are missing/invalid or mistakenly set to test IDs, release stays disabled
        assertFalse(
            AdMobConfig.isAdsEnabledForBuild(
                isDebugBuild = false,
                useLiveAds = true,
                liveAppId = AdMobConfig.TEST_APP_ID,
                liveBannerAdUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID
            )
        )
        assertEquals(
            "",
            AdMobConfig.activeAppId(
                useLiveAds = true,
                liveAppId = AdMobConfig.TEST_APP_ID,
                isDebugBuild = false
            )
        )
        assertEquals(
            "",
            AdMobConfig.activeBannerAdUnitId(
                useLiveAds = true,
                liveBannerAdUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                isDebugBuild = false
            )
        )

        // Valid live IDs enable ads in release builds
        val validLiveAppId = "ca-app-pub-1234567890123456~1234567890"
        val validLiveBannerId = "ca-app-pub-1234567890123456/0987654321"
        assertTrue(
            AdMobConfig.isAdsEnabledForBuild(
                isDebugBuild = false,
                useLiveAds = true,
                liveAppId = validLiveAppId,
                liveBannerAdUnitId = validLiveBannerId
            )
        )

        // SDK initializer skips initialization when adsEnabled = false
        var initCount = 0
        assertFalse(AdMobInitializer.initializeOnce(context, adsEnabled = false) { initCount++ })
        assertEquals(0, initCount)
        assertFalse(AdMobInitializer.isInitialized())

        // Banner composable renders nothing when adsEnabled = false or when a test ID is passed while useLiveAds = true
        var factoryCalls = 0
        composeRule.setContent {
            GosalaTheme {
                AdMobBannerHost(
                    adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
                    testTag = "release_disabled_banner",
                    adsEnabled = false,
                    useLiveAds = true,
                    isDebugBuild = false,
                    bannerViewFactory = { ctx, _, _, _, _ ->
                        factoryCalls++
                        View(ctx)
                    }
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, factoryCalls)
        composeRule.onNodeWithTag("release_disabled_banner").assertDoesNotExist()
    }

    @Test
    fun `home admin and staff dashboards render safely with admob banner integration`() {
        val publicSession = UserSession(uid = "pub1", role = UserRole.PUBLIC)
        val adminSession = UserSession(uid = "adm1", role = UserRole.ADMIN, staffActive = true)
        val staffSession = UserSession(uid = "stf1", role = UserRole.STAFF, staffActive = true)
        var screenIndex by mutableIntStateOf(0)

        composeRule.setContent {
            GosalaTheme {
                when (screenIndex) {
                    0 -> HomeScreen(
                        language = AppLanguage.HINDI,
                        session = publicSession,
                        summary = PublicSummary(totalCattle = 10, healthyCattle = 10),
                        cattle = emptyList(),
                        feedLogs = emptyList(),
                        finance = emptyList(),
                        donations = emptyList(),
                        onNavigate = {},
                        onQuickAddCattle = {},
                        onQuickAddFeed = {},
                        onQuickAddExpense = {}
                    )
                    1 -> AdminDashboardScreen(
                        language = AppLanguage.HINDI,
                        session = adminSession,
                        cattle = emptyList(),
                        health = emptyList(),
                        feedLogs = emptyList(),
                        staffAccounts = emptyList(),
                        finance = emptyList(),
                        donations = emptyList(),
                        sponsorships = emptyList(),
                        compost = emptyList(),
                        onNavigate = {},
                        onQuickAddCattle = {},
                        onQuickAddFeed = {},
                        onQuickAddExpense = {}
                    )
                    else -> StaffDashboardScreen(
                        language = AppLanguage.HINDI,
                        session = staffSession,
                        cattle = emptyList(),
                        feedLogs = emptyList(),
                        onNavigate = {},
                        onQuickAddCattle = {},
                        onQuickAddFeed = {},
                        onQuickAddExpense = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_hero_card").assertIsDisplayed()

        screenIndex = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_header_card").assertIsDisplayed()

        screenIndex = 2
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("staff_header_card").assertIsDisplayed()
    }
}
