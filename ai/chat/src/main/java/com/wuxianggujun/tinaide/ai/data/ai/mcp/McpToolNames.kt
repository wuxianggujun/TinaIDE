package com.wuxianggujun.tinaide.ai.data.ai.mcp

import java.security.MessageDigest
import kotlin.uuid.Uuid

private const val MAX_FUNCTION_NAME_LENGTH = 64
private const val MAX_DESCRIPTION_DETAILS_LENGTH = 2_048
private const val MAX_NAME_SEGMENT_LENGTH = 18
private const val FUNCTION_NAME_HASH_LENGTH = 16

/** Builds a provider-safe MCP function name while preserving the server/tool identity. */
internal fun mcpToolFunctionName(
    serverId: Uuid,
    serverName: String,
    toolName: String,
    forceDisambiguation: Boolean = false,
): String {
    val legacyName = "mcp__${serverName}__${toolName}"
    val legacyNameIsSafe = legacyName.length <= MAX_FUNCTION_NAME_LENGTH &&
        legacyName.all { character ->
            character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '_' || character == '-'
        }
    if (legacyNameIsSafe && !forceDisambiguation) return legacyName

    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$serverId\u0000$toolName".toByteArray(Charsets.UTF_8))
        .take(FUNCTION_NAME_HASH_LENGTH / 2)
        .joinToString(separator = "") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    val serverSegment = serverName.toFunctionNameSegment().take(MAX_NAME_SEGMENT_LENGTH).ifBlank { "server" }
    val toolSegment = toolName.toFunctionNameSegment().take(MAX_NAME_SEGMENT_LENGTH).ifBlank { "tool" }

    return "mcp_${serverSegment}_${toolSegment}_$digest".take(MAX_FUNCTION_NAME_LENGTH)
}

/** Keeps legacy names when unique and adds server-id hashes only for name collisions. */
internal fun mcpToolFunctionNames(tools: List<Triple<Uuid, String, McpTool>>): List<String> {
    val baseNames = tools.map { (serverId, serverName, tool) ->
        mcpToolFunctionName(serverId, serverName, tool.name)
    }
    val duplicateNames = baseNames.groupingBy { it }
        .eachCount()
        .filterValues { count -> count > 1 }
        .keys

    return tools.mapIndexed { index, (serverId, serverName, tool) ->
        mcpToolFunctionName(
            serverId = serverId,
            serverName = serverName,
            toolName = tool.name,
            forceDisambiguation = baseNames[index] in duplicateNames,
        )
    }
}

internal fun mcpToolDescription(serverName: String, toolName: String, details: String?): String = buildString {
    append("MCP server: ")
    append(serverName)
    append(". Tool: ")
    append(toolName)
    append('.')

    val description = details?.trim().orEmpty()
    if (description.isNotEmpty()) {
        append(' ')
        append(description.take(MAX_DESCRIPTION_DETAILS_LENGTH))
        if (description.length > MAX_DESCRIPTION_DETAILS_LENGTH) append(" … [description truncated]")
    }
}

private fun String.toFunctionNameSegment(): String =
    map { character ->
        if (character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '_') {
            character
        } else {
            '_'
        }
    }.joinToString("").trim('_').ifBlank { "tool" }