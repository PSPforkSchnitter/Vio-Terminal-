package com.example.domain.ai

import com.example.data.local.AiProviderProfileEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JSONObject
)

data class AiToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AiTurnMessage(
    val role: String, // system, user, assistant, tool
    val content: String,
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null
)

data class AiCompletionResult(
    val text: String,
    val toolCalls: List<AiToolCall>,
    val latencyMs: Long
)

class AiApiClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    companion object {
        private val KEY_PATTERNS = listOf(
            Regex("""sk-ant-[A-Za-z0-9_-]{12,}"""),
            Regex("""sk-or-v1-[A-Za-z0-9_-]{12,}"""),
            Regex("""sk-[A-Za-z0-9_-]{16,}"""),
            Regex("""AIza[0-9A-Za-z_-]{20,}"""),
            Regex("""gsk_[A-Za-z0-9]{16,}"""),
            Regex("""csk-[A-Za-z0-9]{16,}"""),
            Regex("""ghp_[A-Za-z0-9]{16,}"""),
            Regex("""github_pat_[A-Za-z0-9_]{16,}"""),
            Regex("""(?<=key=)[A-Za-z0-9_-]{12,}""")
        )

        fun redactSecrets(text: String, explicitSecrets: List<String> = emptyList()): String {
            if (text.isEmpty()) return text
            var sanitized = text
            explicitSecrets
                .map { it.trim() }
                .filter { it.length >= 6 }
                .forEach { secret ->
                    sanitized = sanitized.replace(secret, "[REDACTED]")
                }
            KEY_PATTERNS.forEach { rx ->
                sanitized = rx.replace(sanitized, "[REDACTED]")
            }
            return sanitized
        }
    }

    suspend fun testConnection(profile: AiProviderProfileEntity, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val start = System.currentTimeMillis()
            val res = complete(
                profile = profile,
                apiKey = apiKey,
                messages = listOf(AiTurnMessage("user", "Reply with exactly: OK")),
                tools = emptyList()
            ).getOrThrow()
            val ms = System.currentTimeMillis() - start
            "Connected (${ms}ms): ${res.text.take(60)}"
        }.recoverCatching { err ->
            throw IllegalStateException(redactSecrets(err.message ?: "Connection failed", listOf(apiKey)), err)
        }
    }

    suspend fun complete(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>
    ): Result<AiCompletionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val start = System.currentTimeMillis()
            when (profile.providerType) {
                "GEMINI" -> callGemini(profile, apiKey, messages, tools, start, null)
                "ANTHROPIC" -> callAnthropic(profile, apiKey, messages, tools, start, null)
                else -> callOpenAiCompatible(profile, apiKey, messages, tools, start, null)
            }
        }.recoverCatching { err ->
            throw IllegalStateException(redactSecrets(err.message ?: "Request failed", listOf(apiKey)), err)
        }
    }

    suspend fun completeStreaming(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        onCallCreated: (Call) -> Unit = {},
        onDelta: (String) -> Unit = {}
    ): Result<AiCompletionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val start = System.currentTimeMillis()
            when (profile.providerType) {
                "GEMINI" -> callGeminiStreaming(profile, apiKey, messages, tools, start, onCallCreated, onDelta)
                "ANTHROPIC" -> callAnthropicStreaming(profile, apiKey, messages, tools, start, onCallCreated, onDelta)
                else -> callOpenAiStreaming(profile, apiKey, messages, tools, start, onCallCreated, onDelta)
            }
        }.recoverCatching { err ->
            throw IllegalStateException(redactSecrets(err.message ?: "Streaming request failed", listOf(apiKey)), err)
        }
    }

    private fun buildOpenAiPayload(
        profile: AiProviderProfileEntity,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        stream: Boolean
    ): JSONObject {
        val msgArray = JSONArray()
        messages.forEach { m ->
            val obj = JSONObject().put("role", m.role)
            if (m.role == "assistant" && m.toolCalls.isNotEmpty()) {
                obj.put("content", m.content.ifBlank { JSONObject.NULL })
                val tcArr = JSONArray()
                m.toolCalls.forEach { tc ->
                    tcArr.put(
                        JSONObject()
                            .put("id", tc.id)
                            .put("type", "function")
                            .put(
                                "function",
                                JSONObject()
                                    .put("name", tc.name)
                                    .put("arguments", tc.argumentsJson)
                            )
                    )
                }
                obj.put("tool_calls", tcArr)
            } else if (m.role == "tool") {
                obj.put("tool_call_id", m.toolCallId ?: "call_0")
                obj.put("content", m.content)
            } else {
                obj.put("content", m.content)
            }
            msgArray.put(obj)
        }

        val payload = JSONObject()
            .put("model", profile.modelId)
            .put("messages", msgArray)
            .put("temperature", profile.temperature.toDouble())
        if (stream) payload.put("stream", true)

        if (tools.isNotEmpty()) {
            val toolsArr = JSONArray()
            tools.forEach { t ->
                toolsArr.put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", t.name)
                                .put("description", t.description)
                                .put("parameters", t.parametersSchema)
                        )
                )
            }
            payload.put("tools", toolsArr)
        }
        return payload
    }

    private fun buildOpenAiRequest(profile: AiProviderProfileEntity, apiKey: String, payload: JSONObject): Request {
        val reqBuilder = Request.Builder()
            .url(profile.baseUrl.trim())
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (profile.providerType == "OPENROUTER" || profile.baseUrl.contains("openrouter", true) || profile.baseUrl.contains("kilocode", true)) {
            reqBuilder.header("HTTP-Referer", "https://vioterminal.local")
            reqBuilder.header("X-Title", "Vio Terminal")
        }
        return reqBuilder.build()
    }

    private fun callOpenAiCompatible(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: ((Call) -> Unit)?
    ): AiCompletionResult {
        val payload = buildOpenAiPayload(profile, messages, tools, stream = false)
        val call = client.newCall(buildOpenAiRequest(profile, apiKey, payload))
        onCallCreated?.invoke(call)
        call.execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(redactSecrets("HTTP ${resp.code}: ${bodyStr.take(300)}", listOf(apiKey)))
            }
            val json = JSONObject(bodyStr)
            val choice = json.getJSONArray("choices").getJSONObject(0)
            val msg = choice.getJSONObject("message")
            val text = msg.optString("content", "").let { if (it == "null") "" else it }
            val calls = mutableListOf<AiToolCall>()
            val tcArr = msg.optJSONArray("tool_calls")
            if (tcArr != null) {
                for (i in 0 until tcArr.length()) {
                    val tc = tcArr.getJSONObject(i)
                    val fn = tc.getJSONObject("function")
                    calls.add(
                        AiToolCall(
                            id = tc.optString("id", "call_$i"),
                            name = fn.getString("name"),
                            argumentsJson = fn.optString("arguments", "{}")
                        )
                    )
                }
            }
            return AiCompletionResult(text = text, toolCalls = calls, latencyMs = System.currentTimeMillis() - startMs)
        }
    }

    private fun callOpenAiStreaming(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: (Call) -> Unit,
        onDelta: (String) -> Unit
    ): AiCompletionResult {
        val payload = buildOpenAiPayload(profile, messages, tools, stream = true)
        val call = client.newCall(buildOpenAiRequest(profile, apiKey, payload))
        onCallCreated(call)
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                throw IllegalStateException(redactSecrets("HTTP ${resp.code}: ${errBody.take(300)}", listOf(apiKey)))
            }
            val contentType = resp.header("Content-Type").orEmpty()
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            if (!contentType.contains("text/event-stream", ignoreCase = true)) {
                val raw = body.string()
                val json = JSONObject(raw)
                val choice = json.getJSONArray("choices").getJSONObject(0)
                val msg = choice.getJSONObject("message")
                val text = msg.optString("content", "").let { if (it == "null") "" else it }
                if (text.isNotEmpty()) onDelta(text)
                val calls = mutableListOf<AiToolCall>()
                val tcArr = msg.optJSONArray("tool_calls")
                if (tcArr != null) {
                    for (i in 0 until tcArr.length()) {
                        val tc = tcArr.getJSONObject(i)
                        val fn = tc.getJSONObject("function")
                        calls.add(AiToolCall(tc.optString("id", "call_$i"), fn.getString("name"), fn.optString("arguments", "{}")))
                    }
                }
                return AiCompletionResult(text, calls, System.currentTimeMillis() - startMs)
            }

            val textBuilder = StringBuilder()
            val tcBuilders = linkedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>() // id, name, args
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]" || data.isBlank()) continue
                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val choices = obj.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue
                    val chunk = delta.optString("content", "")
                    if (chunk.isNotEmpty() && chunk != "null") {
                        textBuilder.append(chunk)
                        onDelta(chunk)
                    }
                    val tcDelta = delta.optJSONArray("tool_calls")
                    if (tcDelta != null) {
                        for (i in 0 until tcDelta.length()) {
                            val item = tcDelta.getJSONObject(i)
                            val idx = item.optInt("index", i)
                            val acc = tcBuilders.getOrPut(idx) {
                                Triple(StringBuilder(), StringBuilder(), StringBuilder())
                            }
                            item.optString("id", "").takeIf { it.isNotEmpty() }?.let { acc.first.append(it) }
                            val fn = item.optJSONObject("function")
                            fn?.optString("name", "")?.takeIf { it.isNotEmpty() }?.let { acc.second.append(it) }
                            fn?.optString("arguments", "")?.takeIf { it.isNotEmpty() }?.let { acc.third.append(it) }
                        }
                    }
                }
            }
            val calls = tcBuilders.entries.sortedBy { it.key }.mapNotNull { (idx, triple) ->
                val name = triple.second.toString()
                if (name.isBlank()) null
                else AiToolCall(
                    id = triple.first.toString().ifBlank { "call_$idx" },
                    name = name,
                    argumentsJson = triple.third.toString().ifBlank { "{}" }
                )
            }
            return AiCompletionResult(textBuilder.toString(), calls, System.currentTimeMillis() - startMs)
        }
    }

    private fun buildAnthropicPayload(
        profile: AiProviderProfileEntity,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        stream: Boolean
    ): JSONObject {
        val systemText = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val msgArray = JSONArray()
        messages.filter { it.role != "system" }.forEach { m ->
            when (m.role) {
                "assistant" -> {
                    val blocks = JSONArray()
                    if (m.content.isNotBlank()) {
                        blocks.put(JSONObject().put("type", "text").put("text", m.content))
                    }
                    m.toolCalls.forEach { tc ->
                        blocks.put(
                            JSONObject()
                                .put("type", "tool_use")
                                .put("id", tc.id)
                                .put("name", tc.name)
                                .put("input", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                        )
                    }
                    msgArray.put(JSONObject().put("role", "assistant").put("content", blocks))
                }
                "tool" -> {
                    val blocks = JSONArray().put(
                        JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", m.toolCallId ?: "call_0")
                            .put("content", m.content)
                    )
                    msgArray.put(JSONObject().put("role", "user").put("content", blocks))
                }
                else -> {
                    msgArray.put(JSONObject().put("role", "user").put("content", m.content))
                }
            }
        }

        val payload = JSONObject()
            .put("model", profile.modelId)
            .put("max_tokens", 4096)
            .put("temperature", profile.temperature.toDouble())
            .put("messages", msgArray)
        if (stream) payload.put("stream", true)
        if (systemText.isNotBlank()) payload.put("system", systemText)
        if (tools.isNotEmpty()) {
            val toolsArr = JSONArray()
            tools.forEach { t ->
                toolsArr.put(
                    JSONObject()
                        .put("name", t.name)
                        .put("description", t.description)
                        .put("input_schema", t.parametersSchema)
                )
            }
            payload.put("tools", toolsArr)
        }
        return payload
    }

    private fun callAnthropic(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: ((Call) -> Unit)?
    ): AiCompletionResult {
        require(apiKey.isNotBlank()) { "Anthropic API key is required" }
        val payload = buildAnthropicPayload(profile, messages, tools, stream = false)
        val req = Request.Builder()
            .url(profile.baseUrl.trim())
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .build()

        val call = client.newCall(req)
        onCallCreated?.invoke(call)
        call.execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(redactSecrets("Anthropic HTTP ${resp.code}: ${bodyStr.take(300)}", listOf(apiKey)))
            val json = JSONObject(bodyStr)
            val contentArr = json.optJSONArray("content") ?: JSONArray()
            val textBuilder = StringBuilder()
            val calls = mutableListOf<AiToolCall>()
            for (i in 0 until contentArr.length()) {
                val block = contentArr.getJSONObject(i)
                when (block.optString("type")) {
                    "text" -> textBuilder.append(block.optString("text"))
                    "tool_use" -> calls.add(
                        AiToolCall(
                            id = block.optString("id"),
                            name = block.getString("name"),
                            argumentsJson = block.optJSONObject("input")?.toString() ?: "{}"
                        )
                    )
                }
            }
            return AiCompletionResult(
                text = textBuilder.toString(),
                toolCalls = calls,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
    }

    private fun callAnthropicStreaming(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: (Call) -> Unit,
        onDelta: (String) -> Unit
    ): AiCompletionResult {
        require(apiKey.isNotBlank()) { "Anthropic API key is required" }
        val payload = buildAnthropicPayload(profile, messages, tools, stream = true)
        val req = Request.Builder()
            .url(profile.baseUrl.trim())
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .build()

        val call = client.newCall(req)
        onCallCreated(call)
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                throw IllegalStateException(redactSecrets("Anthropic HTTP ${resp.code}: ${errBody.take(300)}", listOf(apiKey)))
            }
            val body = resp.body ?: throw IllegalStateException("Empty Anthropic stream body")
            val textBuilder = StringBuilder()
            val toolAcc = linkedMapOf<Int, Triple<String, String, StringBuilder>>()
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isBlank()) continue
                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    when (obj.optString("type")) {
                        "content_block_start" -> {
                            val idx = obj.optInt("index", 0)
                            val block = obj.optJSONObject("content_block") ?: continue
                            if (block.optString("type") == "tool_use") {
                                toolAcc[idx] = Triple(
                                    block.optString("id", "tool_$idx"),
                                    block.optString("name", ""),
                                    StringBuilder()
                                )
                            }
                        }
                        "content_block_delta" -> {
                            val idx = obj.optInt("index", 0)
                            val delta = obj.optJSONObject("delta") ?: continue
                            when (delta.optString("type")) {
                                "text_delta" -> {
                                    val chunk = delta.optString("text", "")
                                    if (chunk.isNotEmpty()) {
                                        textBuilder.append(chunk)
                                        onDelta(chunk)
                                    }
                                }
                                "input_json_delta" -> {
                                    toolAcc[idx]?.third?.append(delta.optString("partial_json", ""))
                                }
                            }
                        }
                    }
                }
            }
            val calls = toolAcc.entries.sortedBy { it.key }.mapNotNull { (_, t) ->
                if (t.second.isBlank()) null
                else AiToolCall(t.first, t.second, t.third.toString().ifBlank { "{}" })
            }
            return AiCompletionResult(textBuilder.toString(), calls, System.currentTimeMillis() - startMs)
        }
    }

    private fun buildGeminiPayload(
        profile: AiProviderProfileEntity,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>
    ): JSONObject {
        val systemText = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val contents = JSONArray()
        messages.filter { it.role != "system" }.forEach { m ->
            val parts = JSONArray()
            when (m.role) {
                "assistant" -> {
                    if (m.content.isNotBlank()) parts.put(JSONObject().put("text", m.content))
                    m.toolCalls.forEach { tc ->
                        parts.put(
                            JSONObject().put(
                                "functionCall",
                                JSONObject()
                                    .put("name", tc.name)
                                    .put("args", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                            )
                        )
                    }
                    contents.put(JSONObject().put("role", "model").put("parts", parts))
                }
                "tool" -> {
                    parts.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject()
                                .put("name", m.toolName ?: "tool")
                                .put("response", JSONObject().put("result", m.content))
                        )
                    )
                    contents.put(JSONObject().put("role", "user").put("parts", parts))
                }
                else -> {
                    parts.put(JSONObject().put("text", m.content))
                    contents.put(JSONObject().put("role", "user").put("parts", parts))
                }
            }
        }

        val payload = JSONObject()
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", profile.temperature.toDouble()))

        if (systemText.isNotBlank()) {
            payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
        }

        if (tools.isNotEmpty()) {
            val decls = JSONArray()
            tools.forEach { t ->
                decls.put(
                    JSONObject()
                        .put("name", t.name)
                        .put("description", t.description)
                        .put("parameters", t.parametersSchema)
                )
            }
            payload.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
        }
        return payload
    }

    private fun callGemini(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: ((Call) -> Unit)?
    ): AiCompletionResult {
        require(apiKey.isNotBlank()) { "Gemini API key is required" }
        val base = profile.baseUrl.trimEnd('/')
        val url = "$base/models/${profile.modelId}:generateContent?key=$apiKey"
        val payload = buildGeminiPayload(profile, messages, tools)

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .build()

        val call = client.newCall(req)
        onCallCreated?.invoke(call)
        call.execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(redactSecrets("Gemini HTTP ${resp.code}: ${bodyStr.take(300)}", listOf(apiKey)))
            val json = JSONObject(bodyStr)
            val candidate = json.getJSONArray("candidates").getJSONObject(0)
            val parts = candidate.getJSONObject("content").optJSONArray("parts") ?: JSONArray()
            val textBuilder = StringBuilder()
            val calls = mutableListOf<AiToolCall>()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text")) textBuilder.append(p.getString("text"))
                if (p.has("functionCall")) {
                    val fc = p.getJSONObject("functionCall")
                    calls.add(
                        AiToolCall(
                            id = "gemini_$i",
                            name = fc.getString("name"),
                            argumentsJson = fc.optJSONObject("args")?.toString() ?: "{}"
                        )
                    )
                }
            }
            return AiCompletionResult(
                text = textBuilder.toString(),
                toolCalls = calls,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }
    }

    private fun callGeminiStreaming(
        profile: AiProviderProfileEntity,
        apiKey: String,
        messages: List<AiTurnMessage>,
        tools: List<ToolDefinition>,
        startMs: Long,
        onCallCreated: (Call) -> Unit,
        onDelta: (String) -> Unit
    ): AiCompletionResult {
        require(apiKey.isNotBlank()) { "Gemini API key is required" }
        val base = profile.baseUrl.trimEnd('/')
        val url = "$base/models/${profile.modelId}:streamGenerateContent?alt=sse&key=$apiKey"
        val payload = buildGeminiPayload(profile, messages, tools)

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .build()

        val call = client.newCall(req)
        onCallCreated(call)
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                throw IllegalStateException(redactSecrets("Gemini HTTP ${resp.code}: ${errBody.take(300)}", listOf(apiKey)))
            }
            val body = resp.body ?: throw IllegalStateException("Empty Gemini stream")
            val textBuilder = StringBuilder()
            val calls = mutableListOf<AiToolCall>()
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isBlank() || data == "[DONE]") continue
                    val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val candidates = json.optJSONArray("candidates") ?: continue
                    if (candidates.length() == 0) continue
                    val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: continue
                    for (i in 0 until parts.length()) {
                        val p = parts.getJSONObject(i)
                        if (p.has("text")) {
                            val chunk = p.getString("text")
                            textBuilder.append(chunk)
                            onDelta(chunk)
                        }
                        if (p.has("functionCall")) {
                            val fc = p.getJSONObject("functionCall")
                            calls.add(
                                AiToolCall(
                                    id = "gemini_${calls.size}",
                                    name = fc.getString("name"),
                                    argumentsJson = fc.optJSONObject("args")?.toString() ?: "{}"
                                )
                            )
                        }
                    }
                }
            }
            return AiCompletionResult(textBuilder.toString(), calls, System.currentTimeMillis() - startMs)
        }
    }
}
