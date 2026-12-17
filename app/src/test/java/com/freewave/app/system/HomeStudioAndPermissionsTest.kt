package com.freewave.app.system

import android.Manifest
import android.app.Application
import android.provider.Settings
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.ui.ytm.timeOfDayGreeting
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class HomeStudioAndPermissionsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun adaptiveLauncherMipmapsExistForAllRequiredDensitiesAndManifest() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(context.applicationInfo.icon != 0)

        val resRoot = listOf(
            File("src/main/res"),
            File("app/src/main/res"),
        ).first { it.exists() }

        assertTrue(File(resRoot, "values/ic_launcher_background.xml").exists())
        assertTrue(File(resRoot, "drawable/ic_launcher_monochrome.xml").exists())
        assertTrue(File(resRoot, "mipmap-anydpi-v26/ic_launcher.xml").exists())
        assertTrue(File(resRoot, "mipmap-anydpi-v26/ic_launcher_round.xml").exists())

        listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { density ->
            val dir = File(resRoot, "mipmap-$density")
            assertTrue("Missing $dir/ic_launcher_foreground.png", File(dir, "ic_launcher_foreground.png").length() > 0L)
            assertTrue("Missing $dir/ic_launcher.png", File(dir, "ic_launcher.png").length() > 0L)
            assertTrue("Missing $dir/ic_launcher_round.png", File(dir, "ic_launcher_round.png").length() > 0L)
        }
    }

    @Test
    fun oemBatteryGuidanceReturnsVendorSpecificInstructions() {
        assertTrue(DevicePermissionsAndBatteryHelper.oemBatteryGuidanceForManufacturer("Xiaomi").contains("HyperOS"))
        assertTrue(DevicePermissionsAndBatteryHelper.oemBatteryGuidanceForManufacturer("samsung").contains("Unrestricted"))
        assertTrue(DevicePermissionsAndBatteryHelper.oemBatteryGuidanceForManufacturer("OnePlus").contains("OxygenOS"))
        assertTrue(DevicePermissionsAndBatteryHelper.oemBatteryGuidanceForManufacturer("vivo").contains("Funtouch"))
        assertTrue(DevicePermissionsAndBatteryHelper.oemBatteryGuidanceForManufacturer("Google").contains("Unrestricted"))
    }

    @Test
    fun permissionsOnboardingLogicAndDataStoreFlagPersistence() = runTest {
        assertEquals(
            Manifest.permission.READ_MEDIA_AUDIO,
            DevicePermissionsAndBatteryHelper.audioReadPermissionForSdk(34),
        )
        assertEquals(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            DevicePermissionsAndBatteryHelper.audioReadPermissionForSdk(30),
        )
        assertTrue(DevicePermissionsAndBatteryHelper.isNotificationsPermissionRequired(33))
        assertFalse(DevicePermissionsAndBatteryHelper.isNotificationsPermissionRequired(32))

        val missing = DeviceReadinessStatus(
            notificationsGranted = false,
            mediaAudioGranted = true,
            installUnknownAppsGranted = false,
            batteryUnrestricted = false,
            manufacturerDisplay = "POCO",
            oemBatteryGuidance = "HyperOS",
        )
        val grantedAll = missing.copy(
            notificationsGranted = true,
            installUnknownAppsGranted = true,
            batteryUnrestricted = true,
        )

        assertTrue(DevicePermissionsAndBatteryHelper.shouldShowPermissionsOnboarding(false, missing))
        assertFalse(DevicePermissionsAndBatteryHelper.shouldShowPermissionsOnboarding(true, missing))
        assertFalse(DevicePermissionsAndBatteryHelper.shouldShowPermissionsOnboarding(false, grantedAll))

        val repo = PreferencesRepository(
            PreferenceDataStoreFactory.create(
                scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
                produceFile = { tempFolder.newFile("onboarding_prefs.preferences_pb") },
            ),
        )
        assertFalse(repo.preferences.first().permissionsOnboardingDismissed)
        repo.setPermissionsOnboardingDismissed(true)
        assertTrue(repo.preferences.first().permissionsOnboardingDismissed)
    }

    @Test
    fun deviceIntentsTargetUnknownSourcesAndBatteryOptimizationSettings() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val unknownIntent = DevicePermissionsAndBatteryHelper.createUnknownAppSourcesIntent(context)
        assertTrue(
            unknownIntent.action == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES ||
                unknownIntent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        )

        val batteryIntent = DevicePermissionsAndBatteryHelper.createBatteryUnrestrictedIntent(context)
        assertTrue(
            batteryIntent.action == Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS ||
                batteryIntent.action == Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS ||
                batteryIntent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        )
    }

    @Test
    fun timeOfDayGreetingCoversAllDailyPeriods() {
        assertEquals("Good morning", timeOfDayGreeting(7))
        assertEquals("Good afternoon", timeOfDayGreeting(14))
        assertEquals("Good evening", timeOfDayGreeting(19))
        assertEquals("Late night", timeOfDayGreeting(1))
        assertEquals("Late night", timeOfDayGreeting(23))
    }
}
