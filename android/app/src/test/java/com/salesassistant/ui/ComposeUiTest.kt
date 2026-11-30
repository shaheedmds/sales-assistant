package com.salesassistant.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.salesassistant.core.design.SalesAssistantTheme
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.feature.actions.ScheduleDialog
import com.salesassistant.feature.common.ActionCard
import com.salesassistant.feature.common.dueLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeUiTest {
    @get:Rule val compose = createComposeRule()

    private fun action(due: String?, time: String?, phrase: String? = null, status: ActionStatus = ActionStatus.ACCEPTED) = SalesAction(
        "a", "c", null, "Send quotation", null, "Promised on call", ActionPriority.CRITICAL, ActionType.SEND_QUOTE, ActionSourceType.SALESPERSON_COMMITMENT,
        due, time, phrase, due == null && phrase != null, null, null, 0.9, status, true, "k", emptyList(), null, null, 0, 0,
    )

    @Test fun `schedule dialog requires a date and never pre-fills a time`() {
        var result: Triple<LocalDate, LocalTime?, Boolean>? = null
        compose.setContent { SalesAssistantTheme { ScheduleDialog(null, null, {}) { d, t, a -> result = Triple(d, t, a) } } }
        compose.onNodeWithText("No date was agreed on the call — please choose one.").assertExists()
        compose.onNodeWithTag("confirm_schedule").assertIsNotEnabled()
    }

    @Test fun `schedule dialog with a known date defaults to all-day when no time was said`() {
        var result: Triple<LocalDate, LocalTime?, Boolean>? = null
        val d = LocalDate.of(2026, 12, 4)
        compose.setContent { SalesAssistantTheme { ScheduleDialog(d, null, {}) { a, b, c -> result = Triple(a, b, c) } } }
        compose.onNodeWithTag("confirm_schedule").assertIsEnabled().performClick()
        assertEquals(Triple(d, null, true), result)
    }

    @Test fun `switching to a specific time requires picking one`() {
        compose.setContent { SalesAssistantTheme { ScheduleDialog(LocalDate.of(2026, 12, 4), null, {}) { _, _, _ -> } } }
        compose.onNodeWithText("At a specific time").performClick()
        compose.onNodeWithTag("confirm_schedule").assertIsNotEnabled()
        compose.onNodeWithText("No time was mentioned on the call.").assertExists()
    }

    @Test fun `action card shows priority, approval state and completes`() {
        var done = false
        compose.setContent { SalesAssistantTheme { ActionCard(action("2026-11-29", null), "Priya", onOpen = {}, onComplete = { done = true }) } }
        compose.onNodeWithText("Critical").assertExists()
        compose.onNodeWithText("Send quotation").assertExists()
        compose.onNodeWithContentDescriptionCompat("Mark done").performClick()
        assertTrue(done)
    }

    @Test fun `suggested actions cannot be completed before approval`() {
        compose.setContent { SalesAssistantTheme { ActionCard(action(null, null, status = ActionStatus.SUGGESTED), null, onOpen = {}, onComplete = {}) } }
        compose.onNodeWithText("Needs approval").assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescriptionCompat("Mark done"))
    }

    @Test fun `due labels never invent dates`() {
        val today = LocalDate.of(2026, 11, 29)
        assertEquals("No date", dueLabel(action(null, null), today))
        assertEquals("“next week” — date needs confirming", dueLabel(action(null, null, "next week"), today))
        assertEquals("Today · 3:00 PM", dueLabel(action("2026-11-29", "15:00"), today))
        assertTrue(dueLabel(action("2026-11-20", null), today).startsWith("Overdue"))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithContentDescriptionCompat(d: String) =
        onNode(androidx.compose.ui.test.hasContentDescription(d))
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionCompat(d: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNodes().size
}
