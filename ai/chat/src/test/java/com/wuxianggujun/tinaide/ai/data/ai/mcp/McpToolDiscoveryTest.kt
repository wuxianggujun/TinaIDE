package com.wuxianggujun.tinaide.ai.data.ai.mcp

import kotlin.uuid.Uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolDiscoveryTest {
    @Test
    fun `tool discovery is scoped to enabled servers selected by the active assistant`() {
        val selectedServerId = Uuid.parse("00000000-0000-0000-0000-000000000001")
        val disabledServerId = Uuid.parse("00000000-0000-0000-0000-000000000002")
        val unselectedServerId = Uuid.parse("00000000-0000-0000-0000-000000000003")
        val selectedTool = McpTool(name = "search-docs")
        val servers = listOf(
            McpServerConfig.StreamableHTTPServer(
                id = selectedServerId,
                commonOptions = McpCommonOptions(
                    name = "Docs",
                    tools = listOf(selectedTool, McpTool(name = "disabled-tool", enable = false)),
                ),
                url = "https://docs.example/mcp",
            ),
            McpServerConfig.StreamableHTTPServer(
                id = disabledServerId,
                commonOptions = McpCommonOptions(
                    name = "Disabled",
                    enable = false,
                    tools = listOf(McpTool(name = "hidden")),
                ),
                url = "https://disabled.example/mcp",
            ),
            McpServerConfig.StreamableHTTPServer(
                id = unselectedServerId,
                commonOptions = McpCommonOptions(name = "Unselected", tools = listOf(McpTool(name = "not-selected"))),
                url = "https://unselected.example/mcp",
            ),
        )

        val tools = availableMcpTools(servers, setOf(selectedServerId, disabledServerId))

        assertEquals(listOf(Triple(selectedServerId, "Docs", selectedTool)), tools)
    }

    @Test
    fun `connection identity notices endpoint and credential changes but ignores tool metadata refresh`() {
        val serverId = Uuid.parse("00000000-0000-0000-0000-000000000011")
        val original = McpServerConfig.StreamableHTTPServer(
            id = serverId,
            commonOptions = McpCommonOptions(
                name = "Docs",
                headers = listOf("Authorization" to "Bearer test"),
                tools = listOf(McpTool(name = "search", description = "old description")),
            ),
            url = "https://docs.example/mcp",
        )

        assertTrue(
            sameMcpConnectionConfig(
                original,
                original.copy(
                    commonOptions = original.commonOptions.copy(
                        tools = listOf(McpTool(name = "search", description = "new description")),
                    ),
                ),
            ),
        )
        assertFalse(sameMcpConnectionConfig(original, original.copy(url = "https://new.example/mcp")))
        assertFalse(
            sameMcpConnectionConfig(
                original,
                original.copy(
                    commonOptions = original.commonOptions.copy(
                        headers = listOf("Authorization" to "Bearer changed"),
                    ),
                ),
            ),
        )
        assertFalse(
            sameMcpConnectionConfig(
                original,
                McpServerConfig.SseTransportServer(
                    id = serverId,
                    commonOptions = original.commonOptions,
                    url = original.url,
                ),
            ),
        )
    }

    @Test
    fun `provider function names are safe bounded stable and unique across servers`() {
        val firstServerId = Uuid.parse("00000000-0000-0000-0000-000000000021")
        val secondServerId = Uuid.parse("00000000-0000-0000-0000-000000000022")
        val longToolName = "read / project / " + "a".repeat(100)

        val first = mcpToolFunctionName(firstServerId, "Project Docs", longToolName)
        val repeated = mcpToolFunctionName(firstServerId, "Project Docs", longToolName)
        val otherServer = mcpToolFunctionName(secondServerId, "Project Docs", longToolName)

        assertEquals(first, repeated)
        assertNotEquals(first, otherServer)
        assertTrue(first.length <= 64)
        assertTrue(first.matches(Regex("[A-Za-z0-9_-]+")))
    }

    @Test
    fun `duplicate server display names get unique provider function names`() {
        val firstServerId = Uuid.parse("00000000-0000-0000-0000-000000000041")
        val secondServerId = Uuid.parse("00000000-0000-0000-0000-000000000042")
        val otherServerId = Uuid.parse("00000000-0000-0000-0000-000000000043")
        val tools = listOf(
            Triple(firstServerId, "Docs", McpTool(name = "search")),
            Triple(secondServerId, "Docs", McpTool(name = "search")),
            Triple(otherServerId, "Workspace", McpTool(name = "open")),
        )

        val names = mcpToolFunctionNames(tools)

        assertEquals(3, names.toSet().size)
        assertEquals("mcp__Workspace__open", names[2])
        assertTrue(names.all { it.length <= 64 && it.matches(Regex("[A-Za-z0-9_-]+")) })
    }

    @Test
    fun `valid legacy function names remain stable for pending tool calls`() {
        val serverId = Uuid.parse("00000000-0000-0000-0000-000000000031")

        assertEquals("mcp__Docs__search_files", mcpToolFunctionName(serverId, "Docs", "search_files"))
    }

    @Test
    fun `tool description identifies server and original tool name and bounds remote details`() {
        val description = mcpToolDescription("Project Docs", "read / project", "d".repeat(3_000))

        assertTrue(description.startsWith("MCP server: Project Docs. Tool: read / project."))
        assertTrue(description.endsWith("[description truncated]"))
        assertFalse(description.contains("d".repeat(3_000)))
    }
}