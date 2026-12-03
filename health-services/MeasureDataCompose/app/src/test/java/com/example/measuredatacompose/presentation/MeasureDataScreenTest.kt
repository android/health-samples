/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.measuredatacompose.presentation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.health.services.client.data.DataTypeAvailability
import com.example.measuredatacompose.theme.MeasureDataTheme
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionState
import com.google.accompanist.permissions.PermissionStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalPermissionsApi::class)
@RunWith(RobolectricTestRunner::class)
class MeasureDataScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notMeasuring_showsStartButton() {
        setContent(enabled = false)

        composeRule.onNodeWithText("Start").assertIsDisplayed()
        composeRule.onNodeWithText("Stop").assertDoesNotExist()
    }

    @Test
    fun measuring_showsStopButton() {
        setContent(enabled = true)

        composeRule.onNodeWithText("Stop").assertIsDisplayed()
        composeRule.onNodeWithText("Start").assertDoesNotExist()
    }

    @Test
    fun availableHeartRate_isDisplayed() {
        setContent(hr = 72.4, availability = DataTypeAvailability.AVAILABLE)

        composeRule.onNodeWithText("72").assertIsDisplayed()
    }

    @Test
    fun permissionGranted_buttonClickInvokesCallback() {
        val permissionState = FakePermissionState(PermissionStatus.Granted)
        var clicks = 0

        setContent(permissionState = permissionState, onButtonClick = { clicks++ })
        composeRule.onNodeWithText("Start").performClick()

        assertEquals(1, clicks)
        assertEquals(0, permissionState.requestCount)
    }

    @Test
    fun permissionDenied_buttonClickRequestsPermissionInstead() {
        val permissionState =
            FakePermissionState(PermissionStatus.Denied(shouldShowRationale = false))
        var clicks = 0

        setContent(permissionState = permissionState, onButtonClick = { clicks++ })
        composeRule.onNodeWithText("Start").performClick()

        assertEquals(0, clicks)
        assertEquals(1, permissionState.requestCount)
    }

    private fun setContent(
        hr: Double = 0.0,
        availability: DataTypeAvailability = DataTypeAvailability.AVAILABLE,
        enabled: Boolean = false,
        permissionState: PermissionState = FakePermissionState(PermissionStatus.Granted),
        onButtonClick: () -> Unit = {},
    ) {
        composeRule.setContent {
            MeasureDataTheme {
                MeasureDataScreen(
                    hr = hr,
                    availability = availability,
                    enabled = enabled,
                    onButtonClick = onButtonClick,
                    permissionState = permissionState,
                )
            }
        }
    }

    private class FakePermissionState(
        override val status: PermissionStatus,
    ) : PermissionState {
        override val permission = "android.permission.BODY_SENSORS"

        var requestCount = 0
            private set

        override fun launchPermissionRequest() {
            requestCount++
        }
    }
}
