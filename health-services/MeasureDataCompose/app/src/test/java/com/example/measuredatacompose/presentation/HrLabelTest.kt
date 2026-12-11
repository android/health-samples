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
import androidx.health.services.client.data.DataTypeAvailability
import com.example.measuredatacompose.theme.MeasureDataTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HrLabelTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun available_showsHeartRateRoundedDown() {
        setContent(hr = 121.7, availability = DataTypeAvailability.AVAILABLE)

        composeRule.onNodeWithText("121").assertIsDisplayed()
    }

    @Test
    fun acquiring_showsNoReadingPlaceholder() {
        setContent(hr = 121.0, availability = DataTypeAvailability.ACQUIRING)

        composeRule.onNodeWithText(NO_READING).assertIsDisplayed()
        composeRule.onNodeWithText("121").assertDoesNotExist()
    }

    @Test
    fun unavailable_showsNoReadingPlaceholder() {
        setContent(hr = 121.0, availability = DataTypeAvailability.UNAVAILABLE)

        composeRule.onNodeWithText(NO_READING).assertIsDisplayed()
    }

    @Test
    fun deviceOffBody_showsNoReadingPlaceholder() {
        setContent(
            hr = 121.0,
            availability = DataTypeAvailability.UNAVAILABLE_DEVICE_OFF_BODY,
        )

        composeRule.onNodeWithText(NO_READING).assertIsDisplayed()
    }

    @Test
    fun unknown_showsNoReadingPlaceholder() {
        setContent(hr = 121.0, availability = DataTypeAvailability.UNKNOWN)

        composeRule.onNodeWithText(NO_READING).assertIsDisplayed()
    }

    private fun setContent(hr: Double, availability: DataTypeAvailability) {
        composeRule.setContent {
            MeasureDataTheme {
                HrLabel(hr = hr, availability = availability)
            }
        }
    }

    private companion object {
        // Matches R.string.no_hr_reading.
        const val NO_READING = "--"
    }
}
