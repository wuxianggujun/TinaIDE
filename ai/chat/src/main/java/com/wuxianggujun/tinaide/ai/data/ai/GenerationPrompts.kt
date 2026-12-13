package com.wuxianggujun.tinaide.ai.data.ai

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.wuxianggujun.tinaide.ai.data.model.AssistantMemory
import com.wuxianggujun.tinaide.ai.utils.JsonInstantPretty

/** Keeps changing memory data after stable instructions to preserve a reusable prompt prefix. */
internal fun buildGenerationSystemSections(
    assistantPrompt: String,
    toolPrompts: List<String>,
    memoryPrompt: String?,
): List<String> = buildList {
    val stableInstructions = buildList {
        assistantPrompt.takeIf { it.isNotBlank() }?.let(::add)
        addAll(toolPrompts.filter { it.isNotBlank() })
    }.joinToString("\n")
    stableInstructions.takeIf { it.isNotBlank() }?.let(::add)
    memoryPrompt?.takeIf { it.isNotBlank() }?.let(::add)
}

internal fun buildMemoryPrompt(memories: List<AssistantMemory>) =
    buildString {
        appendLine()
        append("**Memories**")
        appendLine()
        append("These are memories stored via the memory_tool that you can reference in future conversations.")
        appendLine()
        val json = buildJsonArray {
            memories.forEach { memory ->
                add(buildJsonObject {
                    put("id", memory.id)
                    put("content", memory.content)
                })
            }
        }
        append(JsonInstantPretty.encodeToString(json))
        appendLine()
    }
