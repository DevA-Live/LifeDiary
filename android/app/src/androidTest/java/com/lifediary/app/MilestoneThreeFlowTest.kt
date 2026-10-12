package com.lifediary.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate

/** Actual Gemma 4 through Spring; all durable records remain in the QA device DB. */
class MilestoneThreeFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun waitFor(tag:String,timeout:Long=20000)=ui.waitUntil(timeout){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
    @Test fun eventConversationDraftPreviewEditSaveAndHistory() {
        waitFor("addEvent");val db=LocalStore.get(ui.activity);val day=LocalDate.now().toString()
        val event=db.saveSchedule(null,ScheduleInput("M3 테니스",null,null,day))
        db.put("review",event.id,Review(event.id,event.id,Mood.POSITIVE,"형과 긴 랠리를 해서 즐거웠다."))
        val before=db.all("chat",ChatResult::class.java).map{it.conversation.id}.toSet()
        try {
            ui.onNodeWithText("새로고침").performClick()
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-${event.id}"))
            ui.onNodeWithTag("event-${event.id}").performClick()
            ui.onNodeWithText("이 일정으로 AI 대화").performScrollTo().performClick()
            waitFor("chatInput");ui.onNodeWithTag("chatInput").performTextInput("형과 랠리가 길게 이어져서 재밌었어. 그냥 들어줘.")
            ui.onNodeWithTag("sendChat").performClick()
            ui.waitUntil(175000){db.all("chat",ChatResult::class.java).any{it.conversation.id !in before}}
            ui.waitForIdle();ui.onNodeWithTag("journalError").assertDoesNotExist()
            val chat=db.all("chat",ChatResult::class.java).single{it.conversation.id !in before}
            assertEquals(event.id,chat.conversation.eventId);assertTrue(chat.messages.any{it.role=="assistant"&&it.content.isNotBlank()})
            ui.onNodeWithTag("generateDiary").performClick();waitFor("diaryEditor",175000)
            assertNull(db.get("diary",day,DiaryEntry::class.java))
            val draftText=ui.onNodeWithTag("diaryEditor").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
            val evidence=setOf("형과 긴 랠리를 해서 즐거웠다.","형과 랠리가 길게 이어져서 재밌었어. 그냥 들어줘.")
            assertTrue(draftText.isNotBlank()&&draftText.split(Regex("\\R\\s*\\R")).all{it.trim() in evidence})
            ui.onNodeWithTag("diaryTitle").performTextReplacement("내가 정한 제목")
            ui.onNodeWithTag("diaryEditor").performScrollTo().performTextReplacement("직접 확인하고 수정한 테니스 일기.")
            ui.onNodeWithTag("saveDiary").performScrollTo().performClick();waitFor("diaryContent")
            assertEquals("직접 확인하고 수정한 테니스 일기.",db.get("diary",day,DiaryEntry::class.java)?.content)
            ui.activityRule.scenario.recreate();ui.onNodeWithTag("diaryContent").assertTextContains("직접 확인하고 수정한 테니스 일기.")
            ui.onNodeWithText("달력").performClick();waitFor("addEvent")
            ui.onNodeWithText("☰").performClick();ui.onNodeWithText("지난 AI 대화").performClick()
            ui.onNodeWithText("$day · EVENT_REVIEW · #${chat.conversation.id}").performClick();waitFor("chatInput")
            ui.onNodeWithText("형과 랠리가 길게 이어져서 재밌었어. 그냥 들어줘.").assertExists()
        } finally {
            db.deleteSchedule(event.id);db.remove("diary",day)
            db.all("chat",ChatResult::class.java).filter{it.conversation.id !in before}.forEach{db.remove("chat",it.conversation.id)}
        }
    }
}
