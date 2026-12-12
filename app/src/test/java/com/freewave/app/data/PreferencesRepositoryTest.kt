package com.freewave.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.preferences.UserPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultPreferencesMatchExpectedDefaults() = runTest {
        val repo = createRepository(this)
        val prefs = repo.preferences.first()
        assertEquals(
            UserPreferences(
                streamingQuality = StreamingQuality.AUTO,
                crossfadeMs = 0,
                skipSilence = false,
                replayGainEnabled = true,
                replayGainTargetLufs = -14.0f,
                activeEqPresetId = BuiltInEqPresets.FLAT_ID,
                amoledDark = true,
                dynamicColor = true,
                offlineOnly = false,
                maxStreamCacheMb = 1024,
            ),
            prefs,
        )
    }

    @Test
    fun updatesPersistAndClampValues() = runTest {
        val repo = createRepository(this)

        repo.setStreamingQuality(StreamingQuality.HIGH)
        repo.setCrossfadeMs(25_000)
        repo.setSkipSilence(true)
        repo.setReplayGain(enabled = false, targetLufs = -16.5f)
        repo.setActiveEqPresetId(BuiltInEqPresets.DOLBY_SPATIAL_ID)
        repo.setAmoledDark(false)
        repo.setDynamicColor(false)
        repo.setOfflineOnly(true)
        repo.setMaxStreamCacheMb(2048)

        val updated = repo.preferences.first()
        assertEquals(StreamingQuality.HIGH, updated.streamingQuality)
        assertEquals(12_000, updated.crossfadeMs)
        assertTrue(updated.skipSilence)
        assertFalse(updated.replayGainEnabled)
        assertEquals(-16.5f, updated.replayGainTargetLufs, 0.001f)
        assertEquals(BuiltInEqPresets.DOLBY_SPATIAL_ID, updated.activeEqPresetId)
        assertFalse(updated.amoledDark)
        assertFalse(updated.dynamicColor)
        assertTrue(updated.offlineOnly)
        assertEquals(2048, updated.maxStreamCacheMb)
    }

    private fun createRepository(scope: TestScope): PreferencesRepository {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = TestScope(UnconfinedTestDispatcher(scope.testScheduler)),
            produceFile = { tempFolder.newFile("test_settings.preferences_pb") },
        )
        return PreferencesRepository(dataStore)
    }
}
