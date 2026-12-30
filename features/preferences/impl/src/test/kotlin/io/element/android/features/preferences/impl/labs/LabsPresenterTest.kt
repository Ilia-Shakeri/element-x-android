/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.labs

import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.tasks.ClearCacheUseCase
import io.element.android.features.preferences.impl.tasks.FakeClearCacheUseCase
import io.element.android.libraries.featureflag.api.Feature
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.featureflag.test.FakeFeature
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LabsPresenterTest {
    private val threads = FakeFeature(key = FeatureFlags.Threads.key, title = "Threads", isInLabs = true)

    @Test
    fun `present - ensures features are displayed in the correct order`() = runTest {
        val availableFeatures = listOf(
            FakeFeature(
                key = "feature_1",
                title = "Feature 1",
                isInLabs = true,
            ),
            FakeFeature(
                key = "feature_2",
                title = "Feature 3",
                isInLabs = true,
            )
        )
        val getAvailableFeaturesResult = lambdaRecorder<Boolean, Boolean, List<Feature>> { _, _ ->
            availableFeatures
        }
        createLabsPresenter(
            featureFlagService = FakeFeatureFlagService(getAvailableFeaturesResult = getAvailableFeaturesResult),
        ).test {
            skipItems(1)
            val receivedFeatures = awaitItem().features
            assertThat(receivedFeatures).hasSize(2)
            assertThat(receivedFeatures[0].key).isEqualTo(availableFeatures[0].key)
            assertThat(receivedFeatures[1].key).isEqualTo(availableFeatures[1].key)
            getAvailableFeaturesResult.assertions().isCalledOnce()
                .with(value(false), value(true))
        }
    }

    @Test
    fun `present - toggling an ordinary feature keeps its description and cache`() = runTest {
        val availableFeatures = listOf(
            FakeFeature(
                key = "feature_1",
                title = "Feature 1",
                description = "Feature description",
                isInLabs = true,
            ),
        )
        val clearCacheUseCase = FakeClearCacheUseCase()
        createLabsPresenter(
            featureFlagService = FakeFeatureFlagService(getAvailableFeaturesResult = { _, _ -> availableFeatures }),
            clearCacheUseCase = clearCacheUseCase,
        ).test {
            skipItems(1)
            val initialItem = awaitItem()
            val feature = initialItem.features.single()
            assertThat(feature.description).isEqualTo("Feature description")
            assertThat(feature.isEnabled).isFalse()

            initialItem.eventSink(LabsEvent.ToggleFeature(feature))
            val enabledState = awaitItem()
            val enabledFeature = enabledState.features.single()
            assertThat(enabledFeature.isEnabled).isTrue()
            assertThat(enabledFeature.description).isEqualTo("Feature description")

            enabledState.eventSink(LabsEvent.ToggleFeature(enabledFeature))
            val disabledState = awaitItem()
            assertThat(disabledState.features.single()).isEqualTo(feature)
            assertThat(disabledState.isApplyingChanges).isFalse()
            advanceUntilIdle()
            assertThat(clearCacheUseCase.executeHasBeenCalled).isFalse()
            expectNoEvents()
        }
    }

    @Test
    fun `present - warns before enabling Threads and clears the cache`() = checkThreadsToggle(initiallyEnabled = false)

    @Test
    fun `present - warns before disabling Threads and clears the cache`() = checkThreadsToggle(initiallyEnabled = true)

    private fun checkThreadsToggle(initiallyEnabled: Boolean) = runTest {
        val clearCacheUseCase = FakeClearCacheUseCase()
        val stringProvider = FakeStringProvider(defaultResult = "Cache warning")
        createLabsPresenter(
            featureFlagService = threadsService(initiallyEnabled),
            clearCacheUseCase = clearCacheUseCase,
            stringProvider = stringProvider,
        ).test {
            skipItems(1)
            val initialItem = awaitItem()
            val feature = initialItem.features.single()
            assertThat(feature.isEnabled).isEqualTo(initiallyEnabled)
            assertThat(feature.description).isEqualTo("Cache warning")
            assertThat(stringProvider.lastResIdParam).isEqualTo(R.string.screen_labs_clear_cache_warning)
            assertThat(initialItem.isApplyingChanges).isFalse()
            assertThat(clearCacheUseCase.executeHasBeenCalled).isFalse()

            initialItem.eventSink(LabsEvent.ToggleFeature(feature))
            val updatedFeature = awaitItem().features.single()
            assertThat(updatedFeature.isEnabled).isEqualTo(!initiallyEnabled)
            assertThat(updatedFeature.description).isEqualTo("Cache warning")
            assertThat(awaitItem().isApplyingChanges).isTrue()
            assertThat(clearCacheUseCase.executeHasBeenCalled).isTrue()
        }
    }

    @Test
    fun `present - a rejected Threads change leaves the state and cache untouched`() = runTest {
        val setFeatureEnabledResult = lambdaRecorder<Feature, Boolean, Boolean> { _, _ -> false }
        val featureFlagService = object : FeatureFlagService by threadsService(initiallyEnabled = false) {
            override suspend fun setFeatureEnabled(feature: Feature, enabled: Boolean) = setFeatureEnabledResult(feature, enabled)
        }
        val clearCacheUseCase = FakeClearCacheUseCase()
        createLabsPresenter(
            featureFlagService = featureFlagService,
            clearCacheUseCase = clearCacheUseCase,
        ).test {
            skipItems(1)
            val state = awaitItem()
            state.eventSink(LabsEvent.ToggleFeature(state.features.single()))
            advanceUntilIdle()
            setFeatureEnabledResult.assertions().isCalledOnce().with(value(threads), value(true))
            assertThat(clearCacheUseCase.executeHasBeenCalled).isFalse()
            expectNoEvents()
        }
    }

    private fun threadsService(initiallyEnabled: Boolean) = FakeFeatureFlagService(
        initialState = mapOf(threads.key to initiallyEnabled),
        getAvailableFeaturesResult = { _, _ -> listOf(threads) },
    )

    private fun createLabsPresenter(
        featureFlagService: FeatureFlagService,
        clearCacheUseCase: ClearCacheUseCase = FakeClearCacheUseCase(),
        stringProvider: FakeStringProvider = FakeStringProvider(),
    ): LabsPresenter {
        return LabsPresenter(
            stringProvider = stringProvider,
            featureFlagService = featureFlagService,
            clearCacheUseCase = clearCacheUseCase,
        )
    }
}
