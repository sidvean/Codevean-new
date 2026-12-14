package com.sidvean.codevean.feature.onboarding

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class FeatureSpotlightTest {

    @Test
    fun settingsRepository_spotlightFlags_defaultFalseAndResettable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repo = SettingsRepository(context)

        // Ensure clean baseline
        repo.resetFeatureSpotlights()
        assertFalse(repo.hasSeenWorkspaceSpotlight.first())
        assertFalse(repo.hasSeenSocialSpotlight.first())

        repo.setWorkspaceSpotlightSeen(true)
        assertTrue(repo.hasSeenWorkspaceSpotlight.first())
        assertFalse(repo.hasSeenSocialSpotlight.first())

        repo.setSocialSpotlightSeen(true)
        assertTrue(repo.hasSeenWorkspaceSpotlight.first())
        assertTrue(repo.hasSeenSocialSpotlight.first())

        repo.resetFeatureSpotlights()
        assertFalse(repo.hasSeenWorkspaceSpotlight.first())
        assertFalse(repo.hasSeenSocialSpotlight.first())
    }

    @Test
    fun resolveValidSpotlightSteps_skipsNullAndEmptyBounds() {
        val validA = SpotlightStep(
            id = SpotlightStepIds.RUN,
            title = "Run",
            body = "Run code",
            targetBounds = Rect(left = 100f, top = 40f, right = 220f, bottom = 92f)
        )
        val missingBounds = SpotlightStep(
            id = SpotlightStepIds.STORIES,
            title = "Stories",
            body = "24h stories",
            targetBounds = null
        )
        val emptyBounds = SpotlightStep(
            id = "empty",
            title = "Empty",
            body = "Zero size",
            targetBounds = Rect.Zero
        )
        val validB = SpotlightStep(
            id = SpotlightStepIds.PROFILE_QR,
            title = "Profile",
            body = "Developer cards",
            targetBounds = Rect(left = 300f, top = 20f, right = 348f, bottom = 68f)
        )

        val resolved = resolveValidSpotlightSteps(listOf(missingBounds, validA, emptyBounds, validB))
        assertEquals(listOf(SpotlightStepIds.RUN, SpotlightStepIds.PROFILE_QR), resolved.map { it.id })
        assertTrue(resolveValidSpotlightSteps(listOf(missingBounds, emptyBounds)).isEmpty())
    }

    @Test
    fun shouldReduceSpotlightMotion_detectsZeroAnimatorScale() {
        assertTrue(shouldReduceSpotlightMotion(0f))
        assertTrue(shouldReduceSpotlightMotion(-1f))
        assertFalse(shouldReduceSpotlightMotion(0.5f))
        assertFalse(shouldReduceSpotlightMotion(1f))
    }

    @Test
    fun computeSpotlightTooltipTopPx_placesBelowTopTargetAndAboveBottomTarget() {
        val containerHeight = 1600f
        val tooltipHeight = 320f
        val topInset = 80f
        val bottomInset = 64f
        val gap = 24f
        val margin = 20f

        // Upper target (e.g. Run button in top bar) -> card placed below target
        val topTarget = Rect(left = 400f, top = 110f, right = 540f, bottom = 170f)
        val belowTop = computeSpotlightTooltipTopPx(
            cutoutRect = topTarget,
            tooltipHeightPx = tooltipHeight,
            containerHeightPx = containerHeight,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            gapPx = gap,
            marginPx = margin
        )
        assertEquals(topTarget.bottom + gap, belowTop, 0.5f)

        // Bottom target (e.g. Core tab in floating dock) -> card placed above target
        val bottomTarget = Rect(left = 300f, top = 1420f, right = 420f, bottom = 1500f)
        val aboveBottom = computeSpotlightTooltipTopPx(
            cutoutRect = bottomTarget,
            tooltipHeightPx = tooltipHeight,
            containerHeightPx = containerHeight,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            gapPx = gap,
            marginPx = margin
        )
        assertEquals(bottomTarget.top - gap - tooltipHeight, aboveBottom, 0.5f)
        assertTrue(aboveBottom >= topInset + margin)
        assertTrue(aboveBottom + tooltipHeight <= containerHeight - bottomInset - margin)
    }

    @Test
    fun canShowSocialFeatureSpotlight_requiresGitHubSignIn() {
        assertFalse(
            com.sidvean.codevean.core.navigation.canShowSocialFeatureSpotlight(
                hasCompletedOnboarding = true,
                hasSeenSocialSpotlight = false,
                hasEvaluatedOnboardingGate = true,
                isGitHubConnected = false,
                isProjectsRoute = true,
                isProjectsContentLoaded = true,
                isSearchActive = false,
                hasActiveSheet = false,
                hasPendingDialog = false,
                hasVisibleAnnouncement = false,
                showUpdateSheet = false,
                isAnySocialOverlayOpen = false
            )
        )
        assertTrue(
            com.sidvean.codevean.core.navigation.canShowSocialFeatureSpotlight(
                hasCompletedOnboarding = true,
                hasSeenSocialSpotlight = false,
                hasEvaluatedOnboardingGate = true,
                isGitHubConnected = true,
                isProjectsRoute = true,
                isProjectsContentLoaded = true,
                isSearchActive = false,
                hasActiveSheet = false,
                hasPendingDialog = false,
                hasVisibleAnnouncement = false,
                showUpdateSheet = false,
                isAnySocialOverlayOpen = false
            )
        )
    }
}
