package dev.blazelight.p4oc

import dev.blazelight.p4oc.core.datastore.LaunchSettings
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.ui.navigation.Screen
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LaunchRoutingTest {

    @Test
    fun `fresh install with no onboarding and no saved server starts Setup`() {
        assertEquals(Screen.Setup.route, resolveLaunchDestination(false, false))
    }

    @Test
    fun `legacy install with saved server but no onboarding flag starts Server`() {
        assertEquals(Screen.Server.route, resolveLaunchDestination(false, true))
    }

    @Test
    fun `onboarding completed with no saved servers starts Server`() {
        assertEquals(Screen.Server.route, resolveLaunchDestination(true, false))
    }

    @Test
    fun `onboarding completed with saved servers starts Server`() {
        assertEquals(Screen.Server.route, resolveLaunchDestination(true, true))
    }

    @Test
    fun `load reads one launch snapshot and resolves with saved servers`() = runTest {
        val store = mockk<SettingsDataStore>(relaxed = true)
        coEvery { store.readLaunchSettings() } returns LaunchSettings(
            onboardingCompleted = false,
            hasSavedServers = true,
        )

        assertEquals(Screen.Server.route, loadLaunchDestination(store))
        coVerify(exactly = 1) { store.readLaunchSettings() }
    }

    @Test
    fun `fresh install loads Setup from persisted inputs`() = runTest {
        val store = mockk<SettingsDataStore>(relaxed = true)
        coEvery { store.readLaunchSettings() } returns LaunchSettings(
            onboardingCompleted = false,
            hasSavedServers = false,
        )

        assertEquals(Screen.Setup.route, loadLaunchDestination(store))
    }

    @Test
    fun `loadLaunchDestination falls back to Setup when the read throws`() = runTest {
        val store = mockk<SettingsDataStore>(relaxed = true)
        coEvery { store.readLaunchSettings() } throws java.io.IOException("corrupt prefs")

        assertEquals(Screen.Setup.route, loadLaunchDestination(store))
    }

    @Test
    fun `loadLaunchDestination propagates coroutine cancellation`() = runTest {
        val store = mockk<SettingsDataStore>(relaxed = true)
        val cancelled = CancellationException("cancelled")
        coEvery { store.readLaunchSettings() } coAnswers { throw cancelled }

        val thrown = try {
            loadLaunchDestination(store)
            null
        } catch (t: Throwable) {
            t
        }
        assertSame(cancelled, thrown)
    }

    @Test
    fun `loadLaunchDestination does not swallow fatal errors`() = runTest {
        val store = mockk<SettingsDataStore>(relaxed = true)
        val fatal = AssertionError("fatal")
        coEvery { store.readLaunchSettings() } coAnswers { throw fatal }

        val thrown = try {
            loadLaunchDestination(store)
            null
        } catch (t: Throwable) {
            t
        }
        assertSame(fatal, thrown)
    }
}
