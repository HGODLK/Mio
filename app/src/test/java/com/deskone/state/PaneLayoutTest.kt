package com.deskone.state

import com.deskone.core.model.*
import com.deskone.core.storage.ConversationCodec
import com.deskone.data.browser.DesktopViewport
import org.junit.Assert.*
import org.junit.Test

class PaneLayoutTest {
    @Test fun chatCannotCloseAndFourthToolReplacesAnExistingTool() {
        var state = ShellUiState()
        assertEquals(state, state.withPanes(emptyList()))
        for (tool in listOf(WorkbenchTab.CODE,WorkbenchTab.OFFICE,WorkbenchTab.BROWSER,WorkbenchTab.TERMINAL)) {
            state = state.openPane(tool)
            assertTrue(state.panes.size <= 4)
            assertEquals(state.panes.distinct(), state.panes)
            assertTrue(WorkbenchTab.CHAT in state.panes)
            assertTrue(tool in state.panes)
        }
        assertTrue(state.terminalOpen)
        assertFalse(state.withPanes(state.panes - WorkbenchTab.TERMINAL).terminalOpen)
        assertEquals(WorkbenchTab.CHAT, state.moveTo(WorkbenchTab.CHAT,3).panes.last())
    }

    @Test fun dropTargetsFollowDividersAndEdgeDocking() {
        fun drop(count: Int,x: Float,y: Float) = paneDrop(count,x,y,.4f,.6f,false)
        assertEquals(PaneDrop(0,true),drop(2,.8f,.1f))
        assertEquals(PaneDrop(1,true),drop(2,.2f,.98f))
        assertEquals(PaneDrop(2,splitLeft=true),drop(3,.2f,.9f))
        assertEquals(listOf(0,1,2,3), listOf(.1f,.8f).flatMap { y -> listOf(.2f,.7f).map { x -> drop(4,x,y).index } })
    }

    @Test fun phoneKeepsOneToolAndChat() {
        val state = ShellUiState(layoutRatio=DeskRatio.PHONE).openPane(WorkbenchTab.BROWSER).openPane(WorkbenchTab.CODE)
        assertEquals(listOf(WorkbenchTab.CHAT,WorkbenchTab.CODE),state.panes)
    }

    @Test fun messageImageSurvivesHostEchoAndReload() {
        val thread = ChatThread("draft-id","project","新对话")
        assertTrue(thread.isDraft)
        val sent = ChatMessage("u:m",MessageRole.USER,"图片",imageIds=listOf("local-a","local-b"),sendState=SendState.SENDING)
        val merged = ChatHistoryMerge.merge(listOf(sent),listOf(sent.copy(imageIds=listOf("host-image"))))
        val saved = thread.copy(messages=merged)
        assertFalse(saved.isDraft)
        val restored = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(saved))).single()
        assertEquals(sent.imageIds,restored.messages.single().imageIds)
    }

    @Test fun viewportDefaultAndLimits() {
        assertEquals(DesktopViewport(1920,1080,100),DesktopViewport())
        assertTrue(runCatching { DesktopViewport(3840,2560) }.isFailure)
        assertTrue(runCatching { DesktopViewport(zoom=300) }.isFailure)
    }
}
