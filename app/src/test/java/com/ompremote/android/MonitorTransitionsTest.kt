package com.ompremote.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonitorTransitionsTest {
    @Test
    fun finishRequiresAdjacentReliableWorkingAndIdleAndFiresOnce() {
        val transitions = MonitorTransitions()
        assertNull(transitions.observe(AgentState.IDLE))
        assertNull(transitions.observe(AgentState.WORKING))
        assertNull(transitions.observe(AgentState.WORKING))
        assertEquals(MonitorEvent.FINISHED, transitions.observe(AgentState.IDLE))
        assertNull(transitions.observe(AgentState.IDLE))
    }

    @Test
    fun connectionLossUnknownAndOfflineBreakFinishContinuity() {
        for (gap in listOf(null, AgentState.UNKNOWN, AgentState.OFFLINE)) {
            val transitions = MonitorTransitions()
            assertNull(transitions.observe(AgentState.WORKING))
            assertNull(transitions.observe(gap))
            assertNull(transitions.observe(AgentState.IDLE))
            assertNull(transitions.observe(AgentState.WORKING))
            assertEquals(MonitorEvent.FINISHED, transitions.observe(AgentState.IDLE))
        }
    }

    @Test
    fun pendingPromptsAreDeduplicatedAcrossConnectionLossAndUnknown() {
        for ((state, event) in listOf(
            AgentState.APPROVAL to MonitorEvent.APPROVAL,
            AgentState.QUESTION to MonitorEvent.QUESTION,
        )) {
            val transitions = MonitorTransitions()
            assertEquals(event, transitions.observe(state))
            assertNull(transitions.observe(state))
            assertNull(transitions.observe(null))
            assertNull(transitions.observe(AgentState.UNKNOWN))
            assertNull(transitions.observe(state))
        }
    }

    @Test
    fun resolutionClearsPendingPromptAndAllowsLaterAlert() {
        for (resolvedBy in listOf(AgentState.WORKING, AgentState.IDLE, AgentState.OFFLINE)) {
            val transitions = MonitorTransitions()
            assertEquals(MonitorEvent.APPROVAL, transitions.observe(AgentState.APPROVAL))
            assertEquals(MonitorEvent.PROMPT_RESOLVED, transitions.observe(resolvedBy))
            assertNull(transitions.observe(resolvedBy))
            assertEquals(MonitorEvent.APPROVAL, transitions.observe(AgentState.APPROVAL))
        }
    }

    @Test
    fun changedPromptKindReplacesThePendingAlert() {
        val transitions = MonitorTransitions()
        assertEquals(MonitorEvent.APPROVAL, transitions.observe(AgentState.APPROVAL))
        assertEquals(MonitorEvent.QUESTION, transitions.observe(AgentState.QUESTION))
        assertEquals(MonitorEvent.PROMPT_RESOLVED, transitions.observe(AgentState.IDLE))
    }

    @Test
    fun changedApprovalToolNotifiesWithoutAnIdleSample() {
        val transitions = MonitorTransitions()
        assertEquals(MonitorEvent.APPROVAL, transitions.observe(AgentState.APPROVAL, "edit"))
        assertNull(transitions.observe(null))
        assertNull(transitions.observe(AgentState.APPROVAL, "edit"))
        assertEquals(MonitorEvent.APPROVAL, transitions.observe(AgentState.APPROVAL, "bash"))
    }
}
