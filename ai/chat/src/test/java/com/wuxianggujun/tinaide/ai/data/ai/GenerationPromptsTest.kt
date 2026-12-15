package com.wuxianggujun.tinaide.ai.data.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationPromptsTest {
    @Test
    fun `dynamic memory follows stable assistant and tool instructions`() {
        val sections = buildGenerationSystemSections(
            assistantPrompt = "stable assistant instructions",
            toolPrompts = listOf("stable tool instructions", "  "),
            memoryPrompt = "memory updated between turns",
        )

        assertEquals(
            listOf(
                "stable assistant instructions\nstable tool instructions",
                "memory updated between turns",
            ),
            sections,
        )
    }

    @Test
    fun `system prompt builder omits blank sections`() {
        val sections = buildGenerationSystemSections(
            assistantPrompt = "",
            toolPrompts = listOf("", "tool instructions"),
            memoryPrompt = null,
        )

        assertEquals(listOf("tool instructions"), sections)
    }
}