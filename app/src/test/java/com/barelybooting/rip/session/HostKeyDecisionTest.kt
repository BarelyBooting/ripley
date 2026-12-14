package com.barelybooting.rip.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * JVM tests for the host-key decision gate (D-011 item B, and the rule that a late callback cannot authorise an
 * expired attempt). No device needed. The ViewModel's changed-key methods are thin calls into [HostKeyChange]; these
 * tests drive that gate directly.
 */
class HostKeyDecisionTest {

    private fun change() = HostKeyChange("bbs.example", "SHA256:new", "SHA256:saved")

    // Item B: a replacement reached without the confirm stage must not replace.

    @Test
    fun replaceWithoutConfirmStage_doesNotReplace() {
        val req = change()
        assertFalse(req.answer(true), "a replace call at the first stage was accepted")
        assertFalse(req.decision.isDecided(), "a rejected replace call decided the attempt")
        assertEquals(HostKeyChange.Stage.REFUSE_OR_REPLACE, req.stage.value)
        assertFalse(req.decision.await(20), "a replace without the confirm stage reached the connection")
    }

    @Test
    fun replaceAfterConfirmStage_isAccepted() {
        val req = change()
        assertTrue(req.offerReplace())
        assertEquals(HostKeyChange.Stage.CONFIRM_REPLACE, req.stage.value)
        assertTrue(req.answer(true))
        assertTrue(req.decision.await(20))
    }

    @Test
    fun refuseAtFirstStage_refuses() {
        val req = change()
        assertTrue(req.answer(false))
        assertFalse(req.decision.await(20))
    }

    @Test
    fun cancelAtConfirmStage_refuses() {
        val req = change()
        assertTrue(req.offerReplace())
        assertTrue(req.answer(false))
        assertFalse(req.decision.await(20))
    }

    @Test
    fun firstAnswerWins_duplicateCallbackIsIgnored() {
        val req = change()
        assertTrue(req.offerReplace())
        assertTrue(req.answer(true))
        assertFalse(req.answer(false), "a duplicate callback changed a decided attempt")
        assertTrue(req.decision.await(20))
    }

    @Test
    fun lateReplaceAfterTimeout_cannotAuthorise() {
        val req = change()
        assertTrue(req.offerReplace())
        assertFalse(req.decision.await(20), "the attempt did not time out to a refusal")
        assertFalse(req.answer(true), "a late replace was accepted after the timeout")
        assertFalse(req.decision.await(0), "a late replace authorised an expired attempt")
    }

    @Test
    fun offerReplaceAfterRefusal_isIgnored() {
        val req = change()
        assertTrue(req.answer(false))
        assertFalse(req.offerReplace(), "the confirm stage opened after the attempt was refused")
        assertFalse(req.answer(true))
    }

    @Test
    fun offerReplaceAfterTimeout_isIgnored() {
        val req = change()
        assertFalse(req.decision.await(20))
        assertFalse(req.offerReplace(), "the confirm stage opened after the timeout")
        assertEquals(HostKeyChange.Stage.REFUSE_OR_REPLACE, req.stage.value)
    }

    // Trust questions: same first-decision-wins rule.

    @Test
    fun trustRequest_timeoutRefuses_andLateAcceptIsIgnored() {
        val req = TrustRequest("fingerprint")
        assertFalse(req.decision.await(20), "an unanswered trust question was accepted")
        assertFalse(req.decide(true), "a late accept authorised an expired trust question")
        assertFalse(req.decision.await(0))
    }

    @Test
    fun trustRequest_explicitAcceptIsAccepted() {
        val req = TrustRequest("fingerprint")
        assertTrue(req.decide(true))
        assertTrue(req.decision.await(20))
    }
}
