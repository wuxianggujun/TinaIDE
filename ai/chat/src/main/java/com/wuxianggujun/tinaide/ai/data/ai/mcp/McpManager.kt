package com.wuxianggujun.tinaide.ai.data.ai.mcp

import android.util.Log
import androidx.core.net.toUri
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.sse.SSE
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.StringValues
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.ClassDiscriminatorMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import com.wuxianggujun.tinaide.ai.AppScope
import com.wuxianggujun.tinaide.ai.data.datastore.SettingsStore
import com.wuxianggujun.tinaide.ai.data.model.Assistant
import com.wuxianggujun.tinaide.ai.data.files.FilesManager
import com.wuxianggujun.tinaide.ai.data.files.saveUploadFromBytes
import com.wuxianggujun.tinaide.ai.utils.JsonInstant
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private const val TAG = "McpManager"
private const val MAX_RECONNECT_ATTEMPTS = 5
private const val BASE_RECONNECT_DELAY_MS = 1000L
private const val MAX_RECONNECT_DELAY_MS = 30000L
private val TOOL_DISCOVERY_TIMEOUT = 30.seconds

class McpManager(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val filesManager: FilesManager,
) {
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followSslRedirects(true)
        .followRedirects(true)
        .build()

    private val client = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            json(Json {
                prettyPrint = true
                isLenient = true
            })
        }
        install(SSE)
    }

    private val clients = ConcurrentHashMap<McpServerConfig, Client>()
    private val clientLocks = ConcurrentHashMap<Uuid, Mutex>()
    private val reconnectJobs = ConcurrentHashMap<Uuid, Job>()
    private val reconnectAttempts = ConcurrentHashMap<Uuid, Int>()
    val syncingStatus = MutableStateFlow<Map<Uuid, McpStatus>>(mapOf())

    init {
        appScope.launch {
            settingsStore.settingsFlow
                .map { settings -> settings.mcpServers }
                .collect { mcpServerConfigs ->
                    runCatching {
                        Log.i(TAG, "update MCP configs: ${mcpServerConfigs.size} configured")
                        val newConfigs = mcpServerConfigs.filter { config ->
                            config.commonOptions.enable && config.commonOptions.name.isNotBlank()
                        }
                        val currentConfigs = clients.keys.toList()
                        val toRemove = currentConfigs.filter { current ->
                            newConfigs.none { configured -> sameMcpConnectionConfig(current, configured) }
                        }
                        val toAdd = newConfigs.filter { configured ->
                            currentConfigs.none { current -> sameMcpConnectionConfig(current, configured) }
                        }
                        Log.i(TAG, "reconcile MCP clients: add=${toAdd.size}, remove=${toRemove.size}")

                        // Reconcile sequentially so a changed endpoint cannot race its replacement.
                        toRemove.forEach { config ->
                            runCatching { removeClient(config) }
                                .onFailure { Log.e(TAG, "Failed to remove MCP client ${config.id}", it) }
                        }
                        toAdd.forEach { config ->
                            runCatching { addClient(config) }
                                .onFailure { Log.e(TAG, "Failed to add MCP client ${config.id}", it) }
                        }
                    }.onFailure {
                        Log.e(TAG, "Failed to reconcile MCP clients", it)
                    }
                }
        }
    }

    fun getClient(config: McpServerConfig): Client? {
        return clients.entries.find { it.key.id == config.id }?.value
    }

    suspend fun getAllAvailableTools(assistant: Assistant): List<Triple<Uuid, String, McpTool>> {
        val servers = settingsStore.settingsFlow.value.mcpServers
        val selectedConfigs = servers.filter { config ->
            config.commonOptions.enable &&
                config.commonOptions.name.isNotBlank() &&
                config.id in assistant.mcpServers
        }
        val configsWithoutCachedTools = selectedConfigs.filter { config ->
            config.commonOptions.tools.isEmpty() && syncingStatus.value[config.id] != McpStatus.Connected
        }
        val configsWithCachedTools = selectedConfigs.filter { config -> config.commonOptions.tools.isNotEmpty() }

        // Reuse saved tool definitions immediately. Reconnect warm servers in the background so an
        // unavailable endpoint does not make every chat request wait for network discovery.
        configsWithCachedTools.forEach { config ->
            appScope.launch { discoverServerTools(config) }
        }

        // Cold servers still need one bounded discovery attempt before this turn can advertise them.
        // Discover concurrently and enforce one overall deadline rather than N serial deadlines.
        if (configsWithoutCachedTools.isNotEmpty()) {
            val discoveryCompleted = withTimeoutOrNull(TOOL_DISCOVERY_TIMEOUT) {
                coroutineScope {
                    configsWithoutCachedTools
                        .map { config -> async { discoverServerTools(config) } }
                        .awaitAll()
                }
                true
            } ?: false
            if (!discoveryCompleted) {
                Log.w(TAG, "MCP tool discovery exceeded the overall timeout")
            }
        }

        return availableMcpTools(
            servers = settingsStore.settingsFlow.value.mcpServers,
            assistantServerIds = assistant.mcpServers,
        )
    }

    private suspend fun discoverServerTools(config: McpServerConfig) {
        try {
            ensureConnectedClient(config)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "MCP tool discovery failed for ${config.commonOptions.name}", error)
        }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): List<UIMessagePart> {
        val config = settingsStore.settingsFlow.value.mcpServers
            .find { it.id == serverId && it.commonOptions.enable }
            ?: error("MCP server is disabled or no longer configured")
        val client = ensureConnectedClient(config)
        require(config.commonOptions.tools.any { it.enable && it.name == toolName }) {
            "MCP tool '$toolName' is disabled or no longer available on '${config.commonOptions.name}'"
        }
        Log.i(TAG, "callTool: server=${config.commonOptions.name}, tool=$toolName")

        if (client.transport == null) client.connect(getTransport(config))
        val result = client.callTool(
            request = CallToolRequest(
                params = CallToolRequestParams(
                    name = toolName,
                    arguments = args,
                ),
            ),
            options = RequestOptions(timeout = 120.seconds),
        )
        return result.content.map {
            when(it) {
                is TextContent -> UIMessagePart.Text(it.text)
                is ImageContent -> convertImageContentToFilePart(it)
                else -> UIMessagePart.Text(JsonInstant.encodeToString(it))
            }
        }
    }

    private suspend fun ensureConnectedClient(config: McpServerConfig): Client = withContext(Dispatchers.IO) {
        clientLock(config.id).withLock {
            val currentConfig = settingsStore.settingsFlow.value.mcpServers
                .find { it.id == config.id && it.commonOptions.enable && it.commonOptions.name.isNotBlank() }
                ?: error("MCP server is disabled or no longer configured")
            val existing = clients.entries.find { it.key.id == currentConfig.id }
            val status = syncingStatus.value[currentConfig.id] ?: McpStatus.Idle
            if (
                existing == null ||
                !sameMcpConnectionConfig(existing.key, currentConfig) ||
                status != McpStatus.Connected
            ) {
                addClientLocked(currentConfig)
            }

            val resolvedStatus = syncingStatus.value[currentConfig.id] ?: McpStatus.Idle
            if (resolvedStatus != McpStatus.Connected) {
                val message = (resolvedStatus as? McpStatus.Error)?.message
                    ?: error("MCP server '${currentConfig.commonOptions.name}' is not connected")
                error(message)
            }

            clients.entries.find { it.key.id == currentConfig.id }?.value
                ?: error("MCP client disappeared before tool execution")
        }
    }

    private fun clientLock(serverId: Uuid): Mutex =
        clientLocks.computeIfAbsent(serverId) { Mutex() }

    private suspend fun convertImageContentToFilePart(image: ImageContent): UIMessagePart.Image {
        val bytes = Base64.decode(image.data)
        val ext = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(image.mimeType) ?: "bin"
        val entity = filesManager.saveUploadFromBytes(
            bytes = bytes,
            displayName = "mcp_image.$ext",
            mimeType = image.mimeType,
        )
        val uri = filesManager.getFile(entity).toUri()
        Log.i(TAG, "convertImageContentToFilePart: saved mcp image to $uri")
        return UIMessagePart.Image(url = uri.toString())
    }

    private fun getTransport(config: McpServerConfig): AbstractTransport = when (config) {
        is McpServerConfig.SseTransportServer -> {
            SseClientTransport(
                urlString = config.url,
                client = client,
                requestBuilder = {
                    headers.appendAll(StringValues.build {
                        config.commonOptions.headers.forEach {
                            append(it.first, it.second)
                        }
                    })
                },
            )
        }

        is McpServerConfig.StreamableHTTPServer -> {
            StreamableHttpClientTransport(
                url = config.url,
                client = client,
                requestBuilder = {
                    headers.appendAll(StringValues.build {
                        config.commonOptions.headers.forEach {
                            append(it.first, it.second)
                        }
                    })
                }
            )
        }
    }

    suspend fun addClient(config: McpServerConfig) = withContext(Dispatchers.IO) {
        clientLock(config.id).withLock { addClientLocked(config) }
    }

    private suspend fun addClientLocked(config: McpServerConfig) {
        removeClientLocked(config)
        // Closing an existing transport may have scheduled a reconnect from its close callback.
        cancelReconnect(config.id)
        reconnectAttempts[config.id] = 0

        val transport = getTransport(config)
        val client = Client(
            clientInfo = Implementation(
                name = config.commonOptions.name,
                version = "1.0",
            )
        )

        transport.onClose {
            Log.i(TAG, "Transport closed for ${config.commonOptions.name}")
            val currentStatus = syncingStatus.value[config.id]
            if (currentStatus == McpStatus.Connected) {
                scheduleReconnect(config)
            }
        }

        transport.onError { error ->
            Log.e(TAG, "Transport error for ${config.commonOptions.name}: ${error.message}")
            val currentStatus = syncingStatus.value[config.id]
            if (currentStatus == McpStatus.Connected) {
                scheduleReconnect(config)
            }
        }

        clients[config] = client
        try {
            setStatus(config = config, status = McpStatus.Connecting)
            client.connect(transport)
            sync(config)
            setStatus(config = config, status = McpStatus.Connected)
            reconnectAttempts[config.id] = 0
            Log.i(TAG, "addClient: connected ${config.commonOptions.name}")
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                clients.entries
                    .filter { it.key.id == config.id && it.value === client }
                    .forEach { clients.remove(it.key, it.value) }
                syncingStatus.update { current -> current + (config.id to McpStatus.Idle) }
                runCatching { client.close() }
                    .onFailure { closeError -> Log.w(TAG, "Failed to close cancelled MCP client ${config.id}", closeError) }
            }
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Failed to connect MCP server ${config.commonOptions.name}", error)
            setStatus(config = config, status = McpStatus.Error(error.message ?: error.javaClass.name))
        }
    }

    private suspend fun sync(config: McpServerConfig) {
        val client = clients[config] ?: return

        setStatus(config = config, status = McpStatus.Connecting)

        // Update tools
        if (client.transport == null) {
            client.connect(getTransport(config))
        }
        val serverTools = client.listTools().tools
        Log.i(TAG, "sync MCP tools: server=${config.commonOptions.name}, count=${serverTools.size}")
        settingsStore.update { old ->
            old.copy(
                mcpServers = old.mcpServers.map { serverConfig ->
                    if (serverConfig.id != config.id) return@map serverConfig
                    val common = serverConfig.commonOptions
                    val tools = common.tools.toMutableList()

                    // 基于server对比
                    serverTools.forEach { serverTool ->
                        val tool = tools.find { it.name == serverTool.name }
                        if (tool == null) {
                            tools.add(
                                McpTool(
                                    name = serverTool.name,
                                    description = serverTool.description,
                                    enable = true,
                                    inputSchema = serverTool.inputSchema.toSchema()
                                )
                            )
                        } else {
                            val index = tools.indexOf(tool)
                            tools[index] = tool.copy(
                                description = serverTool.description,
                                inputSchema = serverTool.inputSchema.toSchema()
                            )
                        }
                    }

                    // 删除不在server内的
                    tools.removeIf { tool -> serverTools.none { it.name == tool.name } }

                    // 更新clients
                    clients.remove(config)
                    clients.put(
                        config.clone(
                            commonOptions = common.copy(
                                tools = tools
                            )
                        ), client
                    )

                    // 返回新的serverConfig，更新到settings store
                    serverConfig.clone(
                        commonOptions = common.copy(
                            tools = tools
                        )
                    )
                }
            )
        }

        setStatus(config = config, status = McpStatus.Connected)
    }

    suspend fun syncAll() = withContext(Dispatchers.IO) {
        clients.keys.toList().forEach { config ->
            clientLock(config.id).withLock {
                try {
                    sync(config)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Failed to sync MCP server ${config.commonOptions.name}", error)
                    setStatus(config, McpStatus.Error(error.message ?: error.javaClass.name))
                }
            }
        }
    }

    suspend fun removeClient(config: McpServerConfig) = withContext(Dispatchers.IO) {
        clientLock(config.id).withLock { removeClientLocked(config) }
    }

    private suspend fun removeClientLocked(config: McpServerConfig) {
        cancelReconnect(config.id)
        val toRemove = clients.entries.filter { it.key.id == config.id }
        toRemove.forEach { entry ->
            try {
                entry.value.close()
            } catch (error: CancellationException) {
                clients.remove(entry.key, entry.value)
                syncingStatus.update { status -> status - entry.key.id }
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Failed to close MCP client ${entry.key.id}", error)
            }
            clients.remove(entry.key, entry.value)
            syncingStatus.update { status -> status - entry.key.id }
            Log.i(TAG, "removeClient: server=${entry.key.commonOptions.name}, id=${entry.key.id}")
        }
        // Closing a connected transport can invoke onClose and enqueue a reconnect.
        cancelReconnect(config.id)
        reconnectAttempts.remove(config.id)
    }

    private fun scheduleReconnect(config: McpServerConfig) {
        val configId = config.id
        val currentAttempt = (reconnectAttempts[configId] ?: 0) + 1

        if (currentAttempt > MAX_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "Max reconnect attempts reached for ${config.commonOptions.name}")
            appScope.launch {
                setStatus(config, McpStatus.Error("连接断开，已达最大重连次数"))
            }
            return
        }

        reconnectAttempts[configId] = currentAttempt

        // 取消之前的重连任务
        reconnectJobs[configId]?.cancel()

        // 计算指数退避延迟
        val delayMs = calculateBackoffDelay(currentAttempt)
        Log.i(TAG, "Scheduling reconnect for ${config.commonOptions.name}, attempt $currentAttempt/$MAX_RECONNECT_ATTEMPTS, delay ${delayMs}ms")

        reconnectJobs[configId] = appScope.launch {
            try {
                setStatus(config, McpStatus.Reconnecting(currentAttempt, MAX_RECONNECT_ATTEMPTS))
                delay(delayMs)

                // 检查配置是否仍然启用
                val currentConfig = settingsStore.settingsFlow.value.mcpServers
                    .find { it.id == configId && it.commonOptions.enable }

                if (currentConfig == null) {
                    Log.i(TAG, "Config disabled or removed, cancelling reconnect for ${config.commonOptions.name}")
                    return@launch
                }

                Log.i(TAG, "Attempting reconnect for ${config.commonOptions.name}")
                reconnectClient(currentConfig)
            } catch (e: CancellationException) {
                Log.i(TAG, "Reconnect cancelled for ${config.commonOptions.name}")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reconnect failed for ${config.commonOptions.name}", e)
                // 继续尝试重连
                scheduleReconnect(config)
            }
        }
    }

    private fun cancelReconnect(configId: Uuid) {
        reconnectJobs[configId]?.cancel()
        reconnectJobs.remove(configId)
    }

    private fun calculateBackoffDelay(attempt: Int): Long {
        // 指数退避: baseDelay * 2^(attempt-1)，最大不超过 maxDelay
        val exponentialDelay = BASE_RECONNECT_DELAY_MS * (1L shl (attempt - 1).coerceAtMost(10))
        return exponentialDelay.coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    private suspend fun reconnectClient(config: McpServerConfig) = withContext(Dispatchers.IO) {
        clientLock(config.id).withLock {
            // 先关闭旧客户端
            val oldEntry = clients.entries.find { it.key.id == config.id }
            if (oldEntry != null) {
                try {
                    oldEntry.value.close()
                } catch (error: CancellationException) {
                    clients.remove(oldEntry.key, oldEntry.value)
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Failed to close MCP client ${config.id} before reconnect", error)
                }
                clients.remove(oldEntry.key, oldEntry.value)
            }

            val transport = getTransport(config)
            val client = Client(
                clientInfo = Implementation(
                    name = config.commonOptions.name,
                    version = "1.0",
                )
            )

            transport.onClose {
                Log.i(TAG, "Transport closed for ${config.commonOptions.name}")
                val currentStatus = syncingStatus.value[config.id]
                if (currentStatus == McpStatus.Connected) {
                    scheduleReconnect(config)
                }
            }

            transport.onError { error ->
                Log.e(TAG, "Transport error for ${config.commonOptions.name}: ${error.message}")
                val currentStatus = syncingStatus.value[config.id]
                if (currentStatus == McpStatus.Connected) {
                    scheduleReconnect(config)
                }
            }

            clients[config] = client
            setStatus(config, McpStatus.Connecting)
            client.connect(transport)
            sync(config)
            setStatus(config, McpStatus.Connected)
            reconnectAttempts[config.id] = 0
            Log.i(TAG, "Reconnected successfully: ${config.commonOptions.name}")
        }
    }

    private suspend fun setStatus(config: McpServerConfig, status: McpStatus) {
        syncingStatus.update { current -> current + (config.id to status) }
    }

    fun getStatus(config: McpServerConfig): Flow<McpStatus> {
        return syncingStatus.map { it[config.id] ?: McpStatus.Idle }
    }
}

internal fun availableMcpTools(
    servers: List<McpServerConfig>,
    assistantServerIds: Set<Uuid>,
): List<Triple<Uuid, String, McpTool>> = servers
    .filter { server -> server.commonOptions.enable && server.id in assistantServerIds }
    .flatMap { server ->
        server.commonOptions.tools
            .filter { tool -> tool.enable }
            .map { tool -> Triple(server.id, server.commonOptions.name, tool) }
    }

internal fun sameMcpConnectionConfig(first: McpServerConfig, second: McpServerConfig): Boolean {
    if (
        first.id != second.id ||
        first.commonOptions.enable != second.commonOptions.enable ||
        first.commonOptions.name != second.commonOptions.name ||
        first.commonOptions.headers != second.commonOptions.headers
    ) {
        return false
    }

    return when (first) {
        is McpServerConfig.SseTransportServer ->
            second is McpServerConfig.SseTransportServer && first.url == second.url

        is McpServerConfig.StreamableHTTPServer ->
            second is McpServerConfig.StreamableHTTPServer && first.url == second.url
    }
}
@OptIn(ExperimentalSerializationApi::class)
internal val McpJson: Json by lazy {
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
        classDiscriminatorMode = ClassDiscriminatorMode.NONE
        explicitNulls = false
    }
}

private fun ToolSchema.toSchema(): InputSchema {
    return InputSchema.Obj(properties = this.properties ?: JsonObject(emptyMap()), required = this.required)
}
