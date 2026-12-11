package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaQuestionDraftTest {
    private val question = EtaQuestion("What should change?", listOf(
        EtaQuestionOption("Music", ""), EtaQuestionOption("Clock", ""),
    ), multiple = false)

    @Test fun writingAnAlternativeClearsThePreviousSingleChoiceBeforeTyping() {
        val selected = EtaQuestionDraft().toggle(question, 0)
        assertEquals("Music", selected.answer(question))
        val writing = selected.write(question)
        assertTrue(writing.writing)
        assertTrue(writing.selected.isEmpty())
        assertTrue(writing.answer(question).isEmpty())
        val typed = writing.copy(text = "Weather")
        assertEquals("Weather", typed.answer(question))
        val next = typed.toggle(question, 1)
        assertFalse(next.writing)
        assertEquals("Clock", next.answer(question))
    }

    @Test fun pastedWindowsLineBreaksCanBeSubmittedToQwen() {
        val draft = EtaQuestionDraft(text = "first\r\nnext\rthird\u0000\tend", writing = true)
        val value = draft.answer(question)
        assertEquals("first\nnext\nthird\tend", value)
        assertNull(draft.issue(question, emptyList()))
        assertEquals(value, EtaQuestionnaire(listOf(question)).answers(mapOf(0 to value))?.getString("0"))
        assertEquals(EtaQuestionIssue.Blank, draft.copy(text = "\u0000\u001b").issue(question, emptyList()))
    }

    @Test fun aMultipleChoiceKeepsTheCustomAnswerWhileAdjustingOptions() {
        val multi = question.copy(multiple = true)
        val draft = EtaQuestionDraft().toggle(multi, 0).write(multi).copy(text = "Weather").toggle(multi, 1)
        assertEquals("Music, Clock, Weather", draft.answer(multi))
        assertEquals("Clock, Weather", draft.toggle(multi, 0).answer(multi))
    }

    @Test fun aKeyInAnAnswerOrOptionIsBlockedBeforeLeavingTheQuestion() {
        val credentials = listOf(EtaConfig("api-key-value", "example"))
        val typed = EtaQuestionDraft().write(question).copy(text = "token api-key-value")
        val withOption = question.copy(options = listOf(EtaQuestionOption("api-key-value", "")))
        assertEquals(EtaQuestionIssue.ContainsKey, typed.issue(question, credentials))
        assertEquals(EtaQuestionIssue.ContainsKey, EtaQuestionDraft().toggle(withOption, 0).issue(withOption, credentials))
        assertNull(typed.toggle(question, 0).issue(question, credentials))
    }

    @Test fun theLimitAppliesToTheCombinedAnswerWithoutSilentlyDroppingSelectionsOrText() {
        val multi = question.copy(multiple = true)
        val questionnaire = EtaQuestionnaire(listOf(multi))
        val draft = EtaQuestionDraft().toggle(multi, 0).write(multi).copy(text = "x".repeat(993))
        val accepted = draft.answer(multi)
        assertEquals(1000, accepted.length)
        assertNull(draft.issue(multi, emptyList()))
        assertEquals(accepted, questionnaire.answers(mapOf(0 to accepted))?.getString("0"))
        val overflow = draft.copy(text = draft.text + "🌙")
        val tooLong = overflow.answer(multi)
        assertEquals(EtaQuestionIssue.TooLong, overflow.issue(multi, emptyList()))
        assertEquals(accepted + "🌙", tooLong)
        assertNull(questionnaire.answers(mapOf(0 to tooLong)))
    }
}
