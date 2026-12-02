package com.example.domain.ai

import com.example.data.local.McpServerEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class McpDiscoveredTool(
    val name: String,
    val description: String,
    val inputSchemaJson: String
)

data class McpSyncResult(
    val connected: Boolean,
    val tools: List<McpDiscoveredTool>,
    val log: String
)

class McpClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun discoverTools(server: McpServerEntity): McpSyncResult = withContext(Dispatchers.IO) {
        if (server.transport == "HTTP") {
            discoverHttp(server)
        } else {
            discoverStdio(server)
        }
    }

    suspend fun callTool(server: McpServerEntity, toolName: String, argsJson: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rpc = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "tools/call")
                .put(
                    "params",
                    JSONObject()
                        .put("name", toolName)
                        .put("arguments", runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject()))
                )
            if (server.transport == "HTTP") {
                val respStr = postJsonRpc(server.endpointOrCommand, rpc, parseEnv(server.envVarsJson))
                JSONObject(respStr).optJSONObject("result")?.toString(2) ?: respStr
            } else {
                executeStdioRpc(server, rpc)
            }
        }
    }

    private fun discoverHttp(server: McpServerEntity): McpSyncResult {
        val log = StringBuilder()
        return try {
            val headers = parseEnv(server.envVarsJson)
            val initRpc = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "initialize")
                .put(
                    "params",
                    JSONObject()
                        .put("protocolVersion", "2024-11-05")
                        .put("capabilities", JSONObject())
                        .put("clientInfo", JSONObject().put("name", "VioTerminal").put("version", "1.0"))
                )
            val initResp = postJsonRpc(server.endpointOrCommand, initRpc, headers)
            log.appendLine("initialize -> OK (${initResp.take(120)})")

            val listRpc = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 2)
                .put("method", "tools/list")
                .put("params", JSONObject())
            val listResp = postJsonRpc(server.endpointOrCommand, listRpc, headers)
            val tools = parseToolsList(listResp)
            log.appendLine("tools/list -> ${tools.size} tool(s) discovered")
            McpSyncResult(connected = true, tools = tools, log = log.toString())
        } catch (e: Exception) {
            log.appendLine("HTTP MCP error: ${e.message}")
            McpSyncResult(connected = false, tools = emptyList(), log = log.toString())
        }
    }

    private fun discoverStdio(server: McpServerEntity): McpSyncResult {
        return try {
            val listRpc = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/list")
                .put("params", JSONObject())
            val output = executeStdioRpc(server, listRpc)
            val tools = parseToolsList(output)
            McpSyncResult(
                connected = tools.isNotEmpty(),
                tools = tools,
                log = "Stdio output:\n${output.take(600)}"
            )
        } catch (e: Exception) {
            McpSyncResult(
                connected = false,
                tools = emptyList(),
                log = "Stdio MCP unavailable on host shell: ${e.message}. Note: npx/python stdio MCP servers require an active PRoot Linux runtime with Node.js/Python."
            )
        }
    }

    private fun executeStdioRpc(server: McpServerEntity, rpc: JSONObject): String {
        val args = runCatching {
            val arr = JSONArray(server.argsJson)
            List(arr.length()) { idx -> arr.getString(idx) }
        }.getOrDefault(emptyList())
        val cmd = listOf(server.endpointOrCommand) + args
        val pb = ProcessBuilder(cmd)
        parseEnv(server.envVarsJson).forEach { (k, v) -> pb.environment()[k] = v }
        val proc = pb.start()
        BufferedWriter(OutputStreamWriter(proc.outputStream)).use { w ->
            w.write(rpc.toString())
            w.newLine()
            w.flush()
        }
        val out = BufferedReader(InputStreamReader(proc.inputStream)).readLine().orEmpty()
        val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
        proc.destroyForcibly()
        if (out.isBlank() && err.isNotBlank()) throw IllegalStateException(err.take(300))
        return out
    }

    private fun postJsonRpc(url: String, rpc: JSONObject, headers: Map<String, String>): String {
        val builder = Request.Builder()
            .url(url.trim())
            .post(rpc.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
        headers.forEach { (k, v) ->
            if (k.equals("Authorization", true) || k.startsWith("X-", true)) {
                builder.header(k, v)
            }
        }
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${raw.take(250)}")
            // Support SSE-wrapped JSON-RPC lines ("data: {...}")
            val dataLine = raw.lines().firstOrNull { it.startsWith("data:") }?.removePrefix("data:")?.trim()
            return dataLine ?: raw
        }
    }

    private fun parseToolsList(rawJson: String): List<McpDiscoveredTool> {
        val obj = JSONObject(rawJson)
        val result = obj.optJSONObject("result") ?: obj
        val arr = result.optJSONArray("tools") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                add(
                    McpDiscoveredTool(
                        name = item.getString("name"),
                        description = item.optString("description", ""),
                        inputSchemaJson = item.optJSONObject("inputSchema")?.toString()
                            ?: """{"type":"object","properties":{}}"""
                    )
                )
            }
        }
    }

    private fun parseEnv(json: String): Map<String, String> = runCatching {
        val obj = JSONObject(json)
        buildMap { obj.keys().forEach { k -> put(k, obj.optString(k)) } }
    }.getOrDefault(emptyMap())
}
