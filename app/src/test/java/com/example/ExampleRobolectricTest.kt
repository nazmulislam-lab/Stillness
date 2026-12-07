package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.advisor.buildUsageCoachingPrompt
import com.example.data.advisor.parseWeeklyAdvisorReportJson
import com.example.model.AppCategory
import com.example.model.AppUsageEntry
import com.example.model.DailyUsageSummary
import com.example.model.WeeklyUsageSnapshot
import com.example.ui.util.formatDurationMinutes
import com.example.ui.util.formatHour24
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Stillness`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Stillness", appName)
    }

    @Test
    fun `formatters format durations and hours cleanly`() {
        assertEquals("2h 15m", formatDurationMinutes(135))
        assertEquals("45m", formatDurationMinutes(45))
        assertEquals("10 PM", formatHour24(22))
        assertEquals("12 AM", formatHour24(0))
    }

    @Test
    fun `budget streak counts consecutive days within daily goal`() {
        val durationsMinutes = listOf(220, 195, 160, 150, 175, 140, 120)
        val snapshot = buildSnapshot(durationsMinutes)
        assertEquals(5, snapshot.budgetStreakDays(dailyGoalMinutes = 180))
    }

    @Test
    fun `gemini prompt includes top app and structured json parser maps response`() {
        val snapshot = buildSnapshot(listOf(180, 190, 210, 170, 160, 230, 150))
        val prompt = buildUsageCoachingPrompt(
            snapshot = snapshot,
            dailyGoalMinutes = 180,
            windDownStartHour = 22,
        )
        assertTrue(prompt.contains("VideoStream"))
        assertTrue(prompt.contains("180 minutes"))

        val sampleStructuredJson = """
            {
              "headline": "Steady Week With Evening Drift",
              "summary": "Your weekday screen time stayed balanced, while evening video sessions ran past your wind-down hour.",
              "wellBeingScore": 79,
              "patternHighlights": [
                "VideoStream led weekly usage with 14h across 70 opens.",
                "Late-night usage totaled 4h 5m after 10 PM."
              ],
              "suggestions": [
                {
                  "id": "cap_video_evening",
                  "title": "Set a 45m Daily Budget for VideoStream",
                  "rationale": "VideoStream drives most of your evening overrun.",
                  "actionStep": "Add a 45m cap in the Apps tab and switch to audio-only after 10 PM.",
                  "focusTag": "Wind-Down",
                  "impactMinutesPerWeek": 150,
                  "targetAppName": "VideoStream"
                }
              ]
            }
        """.trimIndent()

        val report = parseWeeklyAdvisorReportJson(
            rawJson = sampleStructuredJson,
            weekStartIso = "2026-11-09",
            generatedAtMillis = 123456L,
        )

        assertFalse(report.isSamplePlaceholder)
        assertEquals(79, report.wellBeingScore)
        assertEquals("Steady Week With Evening Drift", report.headline)
        assertEquals(1, report.suggestions.size)
        assertEquals("VideoStream", report.suggestions.first().targetAppName)
    }

    private fun buildSnapshot(dailyMinutes: List<Int>): WeeklyUsageSnapshot {
        val days = dailyMinutes.mapIndexed { idx, mins ->
            DailyUsageSummary(
                dateIso = "2026-11-0${idx + 1}",
                dayLabel = "Day $idx",
                totalTimeMillis = mins * 60_000L,
                totalLaunches = 42,
                longestSessionMillis = 48 * 60_000L,
                lateNightMillis = 35 * 60_000L,
                topAppName = "VideoStream",
                topAppPackage = "com.sample.video",
                categoryMinutes = mapOf(AppCategory.VIDEO to 120 * 60_000L),
                hourlyMinutes = List(24) { if (it == 22) 35 else 5 },
                apps = emptyList(),
            )
        }
        return WeeklyUsageSnapshot(
            weekStartIso = "2026-11-09",
            weekRangeLabel = "Nov 9 – Nov 15",
            dailySummaries = days,
            averageDailyMillis = (dailyMinutes.average() * 60_000L).toLong(),
            weekdayAverageMillis = 180 * 60_000L,
            weekendAverageMillis = 210 * 60_000L,
            totalLaunches = 294,
            lateNightTotalMillis = 245 * 60_000L,
            peakHour = 22,
            topCategory = AppCategory.VIDEO,
            topApps = listOf(
                AppUsageEntry(
                    packageName = "com.sample.video",
                    appName = "VideoStream",
                    category = AppCategory.VIDEO,
                    totalTimeMillis = 840 * 60_000L,
                    launchCount = 70,
                    lastUsedMillis = System.currentTimeMillis(),
                    lateNightMillis = 180 * 60_000L,
                ),
            ),
            hasRealUsageData = true,
        )
    }
}
