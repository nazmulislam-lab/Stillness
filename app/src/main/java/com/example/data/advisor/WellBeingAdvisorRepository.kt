package com.example.data.advisor

import android.util.Log
import com.example.model.WeeklyAdvisorReport
import com.example.model.WeeklyUsageSnapshot
import com.example.model.WellBeingSuggestion
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiAdvisorRepo"

/**
 * Contract for generating weekly digital well-being suggestions from mobile usage patterns.
 */
interface WellBeingAdvisorRepository {
    suspend fun generateWeeklyReport(
        snapshot: WeeklyUsageSnapshot,
        dailyGoalMinutes: Int,
        windDownStartHour: Int,
    ): WeeklyAdvisorReport
}

class GeminiWellBeingAdvisorRepository : WellBeingAdvisorRepository {

    private val weeklyReportSchema = Schema.obj(
        properties = mapOf(
            "headline" to Schema.string(
                description = "Concise, encouraging 4-to-7 word headline summarizing the week's digital rhythm",
            ),
            "summary" to Schema.string(
                description = "Two calm, non-judgmental sentences analyzing the user's weekly screen-time pattern",
            ),
            "wellBeingScore" to Schema.integer(
                description = "Digital well-being balance score between 0 and 100 based on goal adherence, late-night use, and pickup fragmentation",
            ),
            "patternHighlights" to Schema.array(
                items = Schema.string(),
                description = "Three concise, specific observations derived from the user's 7-day usage numbers",
            ),
            "suggestions" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "id" to Schema.string(
                            description = "Short snake_case unique identifier for the suggestion",
                        ),
                        "title" to Schema.string(
                            description = "Clear actionable habit title under 60 characters",
                        ),
                        "rationale" to Schema.string(
                            description = "Why this suggestion directly addresses the user's observed pattern",
                        ),
                        "actionStep" to Schema.string(
                            description = "One concrete, realistic step the user can try this week",
                        ),
                        "focusTag" to Schema.string(
                            description = "Short 1-2 word focus area such as Wind-Down, App Budget, Pickups, Weekend, or Morning Calm",
                        ),
                        "impactMinutesPerWeek" to Schema.integer(
                            description = "Realistic estimated minutes reclaimed per week (between 15 and 420)",
                        ),
                        "targetAppName" to Schema.string(
                            description = "Optional specific app name from the user's top apps list",
                            nullable = true,
                        ),
                    ),
                    optionalProperties = listOf("targetAppName"),
                ),
                description = "Three to four practical, personalized digital well-being suggestions for the coming week",
            ),
        ),
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = weeklyReportSchema
                temperature = 0.6f
            },
        )
    }

    override suspend fun generateWeeklyReport(
        snapshot: WeeklyUsageSnapshot,
        dailyGoalMinutes: Int,
        windDownStartHour: Int,
    ): WeeklyAdvisorReport {
        val prompt = buildUsageCoachingPrompt(
            snapshot = snapshot,
            dailyGoalMinutes = dailyGoalMinutes,
            windDownStartHour = windDownStartHour,
        )

        val response = withTimeout(60_000L) {
            model.generateContent(prompt)
        }
        val rawJson = response.text?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Gemini returned an empty response. Please try again.")

        Log.d(TAG, "Received structured weekly coaching response (${rawJson.length} chars)")
        return parseWeeklyAdvisorReportJson(
            rawJson = rawJson,
            weekStartIso = snapshot.weekStartIso,
        )
    }
}

internal fun buildUsageCoachingPrompt(
    snapshot: WeeklyUsageSnapshot,
    dailyGoalMinutes: Int,
    windDownStartHour: Int,
): String {
    val avgMin = (snapshot.averageDailyMillis / 60_000L).toInt()
    val weekdayAvgMin = (snapshot.weekdayAverageMillis / 60_000L).toInt()
    val weekendAvgMin = (snapshot.weekendAverageMillis / 60_000L).toInt()
    val lateNightMin = (snapshot.lateNightTotalMillis / 60_000L).toInt()
    val streak = snapshot.budgetStreakDays(dailyGoalMinutes)

    val dayLines = snapshot.dailySummaries.joinToString("\n") { day ->
        val mins = (day.totalTimeMillis / 60_000L).toInt()
        val late = (day.lateNightMillis / 60_000L).toInt()
        val longest = (day.longestSessionMillis / 60_000L).toInt()
        "- ${day.dayLabel} (${day.dateIso}): ${mins}m total, ${day.totalLaunches} opens, longest ${longest}m, late-night ${late}m, top app: ${day.topAppName ?: "None"}"
    }

    val topAppLines = if (snapshot.topApps.isEmpty()) {
        "- No specific app sessions logged yet."
    } else {
        snapshot.topApps.take(6).joinToString("\n") { app ->
            val capText = app.dailyLimitMinutes?.let { ", daily budget ${it}m" } ?: ""
            val late = (app.lateNightMillis / 60_000L).toInt()
            "- ${app.appName} (${app.category.label}): ${app.totalMinutes}m/week, ${app.launchCount} opens, ${late}m late-night$capText"
        }
    }

    val dataContextNote = if (snapshot.hasRealUsageData) {
        "Analyze the user's real 7-day mobile usage below and craft specific, warm, non-judgmental digital well-being suggestions."
    } else {
        "The user has just started tracking and has not logged significant screen-time sessions yet. Create an encouraging starter weekly well-being plan anchored to their daily goal and wind-down hour, clearly noting it is a baseline starter plan until 7 days of usage accumulate."
    }

    return """
        You are Stillness, a calm and practical digital well-being coach.
        $dataContextNote

        User Boundaries:
        - Week Range: ${snapshot.weekRangeLabel}
        - Daily Screen-Time Budget: ${dailyGoalMinutes} minutes
        - Wind-Down Start Hour: ${windDownStartHour}:00 (24h)
        - Current Budget Streak: $streak days

        7-Day Summary:
        - Daily Average: ${avgMin}m (Weekdays: ${weekdayAvgMin}m, Weekends: ${weekendAvgMin}m)
        - Total App Opens: ${snapshot.totalLaunches}
        - Late-Night Usage After Wind-Down: ${lateNightMin}m
        - Peak Activity Hour: ${snapshot.peakHour}:00 (24h)
        - Leading Category: ${snapshot.topCategory.label}

        Daily Breakdown:
        $dayLines

        Top Apps This Week:
        $topAppLines

        Instructions:
        - Reference the user's actual numbers, top apps, and timing patterns whenever available.
        - Avoid guilt or harsh tone; focus on small, high-leverage environment shifts and mindful boundaries.
        - Return 3 or 4 concrete suggestions matching the JSON schema.
    """.trimIndent()
}

internal fun parseWeeklyAdvisorReportJson(
    rawJson: String,
    weekStartIso: String,
    generatedAtMillis: Long = System.currentTimeMillis(),
): WeeklyAdvisorReport {
    val json = JSONObject(rawJson)
    val headline = json.optString("headline").ifBlank { "Your Weekly Digital Rhythm" }
    val summary = json.optString("summary").ifBlank {
        "Here is your personalized reflection based on the past 7 days of mobile usage."
    }
    val score = json.optInt("wellBeingScore", 75).coerceIn(0, 100)

    val highlightsArray = json.optJSONArray("patternHighlights")
    val highlights = buildList {
        if (highlightsArray != null) {
            for (i in 0 until highlightsArray.length()) {
                val item = highlightsArray.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    val suggestionsArray = json.optJSONArray("suggestions")
    val suggestions = buildList {
        if (suggestionsArray != null) {
            for (i in 0 until suggestionsArray.length()) {
                val obj = suggestionsArray.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim().ifBlank { "gemini_suggestion_$i" }
                val title = obj.optString("title").trim()
                val rationale = obj.optString("rationale").trim()
                val actionStep = obj.optString("actionStep").trim()
                if (title.isEmpty() || actionStep.isEmpty()) continue
                val focusTag = obj.optString("focusTag").trim().ifBlank { "Habit" }
                val impact = obj.optInt("impactMinutesPerWeek", 45).coerceIn(10, 600)
                val targetApp = if (obj.has("targetAppName") && !obj.isNull("targetAppName")) {
                    obj.optString("targetAppName").trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                add(
                    WellBeingSuggestion(
                        id = id,
                        title = title,
                        rationale = rationale.ifBlank { actionStep },
                        actionStep = actionStep,
                        focusTag = focusTag,
                        impactMinutesPerWeek = impact,
                        targetAppName = targetApp,
                    ),
                )
            }
        }
    }

    if (suggestions.isEmpty()) {
        throw IllegalStateException("Gemini returned no actionable suggestions. Please try again.")
    }

    return WeeklyAdvisorReport(
        weekStartIso = weekStartIso,
        generatedAtMillis = generatedAtMillis,
        isSamplePlaceholder = false,
        headline = headline,
        summary = summary,
        wellBeingScore = score,
        patternHighlights = highlights,
        suggestions = suggestions,
    )
}
