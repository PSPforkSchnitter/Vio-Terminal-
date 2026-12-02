package com.example.domain.ai

import com.example.data.local.McpServerEntity
import com.example.data.local.WorkspaceProjectEntity
import com.example.data.repository.VioRepository
import com.example.domain.files.StorageBridge
import com.example.domain.files.SyntaxHighlighter
import com.example.domain.git.GitManager
import com.example.domain.userspace.UserspaceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class PendingToolAction(
    val toolName: String,
    val argsJson: String,
    val targetPath: String,
    val diffPreview: String?,
    val isDangerous: Boolean
)

class AgentToolExecutor(
    private val storageBridge: StorageBridge,
    private val gitManager: GitManager,
    private val mcpClient: McpClient,
    private val repository: VioRepository,
    private val userspaceRuntime: UserspaceRuntime
) {
    fun builtInTools(mcpServers: List<McpServerEntity>): List<ToolDefinition> {
        val base = mutableListOf(
            ToolDefinition(
                name = "list_files",
                description = "List files and directories inside the active project workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"path":{"type":"string","description":"Relative subdirectory path, or empty for project root."}}}"""
                )
            ),
            ToolDefinition(
                name = "read_file",
                description = "Read UTF-8 content of a file in the active workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"path":{"type":"string","description":"Relative file path"}},"required":["path"]}"""
                )
            ),
            ToolDefinition(
                name = "write_file",
                description = "Create or overwrite a file in the active workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}"""
                )
            ),
            ToolDefinition(
                name = "edit_file",
                description = "Replace an exact substring inside an existing file in the active workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"path":{"type":"string"},"old_text":{"type":"string"},"new_text":{"type":"string"}},"required":["path","old_text","new_text"]}"""
                )
            ),
            ToolDefinition(
                name = "apply_patch",
                description = "Apply a unified diff patch (@@ hunks with '-' removed and '+' added lines) to a file in the active workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"path":{"type":"string"},"patch":{"type":"string"}},"required":["path","patch"]}"""
                )
            ),
            ToolDefinition(
                name = "search_files",
                description = "Search for files matching a name query inside the workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""
                )
            ),
            ToolDefinition(
                name = "run_command",
                description = "Execute a shell command inside the active project workspace directory.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"command":{"type":"string"}},"required":["command"]}"""
                )
            ),
            ToolDefinition(
                name = "run_tests",
                description = "Detect and run project tests (pytest, npm test, or gradle test) inside the workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"command":{"type":"string","description":"Optional explicit test command"}}}"""
                )
            ),
            ToolDefinition(
                name = "git_status",
                description = "Inspect Git branch, modified files, and diff in the active workspace.",
                parametersSchema = JSONObject("""{"type":"object","properties":{}}""")
            ),
            ToolDefinition(
                name = "git_commit",
                description = "Stage changes and create a Git commit inside the active workspace.",
                parametersSchema = JSONObject(
                    """{"type":"object","properties":{"message":{"type":"string"}},"required":["message"]}"""
                )
            )
        )

        mcpServers.filter { it.enabled }.forEach { server ->
            val disabled = runCatching {
                val arr = JSONArray(server.disabledToolsJson)
                (0 until arr.length()).map { arr.getString(it) }.toSet()
            }.getOrDefault(emptySet())

            val toolsArr = runCatching { JSONArray(server.toolsJson) }.getOrDefault(JSONArray())
            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.getJSONObject(i)
                val toolName = t.getString("name")
                if (toolName !in disabled) {
                    val schema = runCatching { JSONObject(t.optString("inputSchemaJson", "{}")) }
                        .getOrDefault(JSONObject("""{"type":"object","properties":{}}"""))
                    base.add(
                        ToolDefinition(
                            name = "mcp__${server.id}__$toolName",
                            description = "[MCP:${server.name}] ${t.optString("description")}",
                            parametersSchema = schema
                        )
                    )
                }
            }
        }

        return base
    }

    fun isDestructiveAction(toolName: String, argsJson: String): Boolean {
        if (toolName != "run_command" && toolName != "run_tests") return false
        val cmd = runCatching { JSONObject(argsJson).optString("command") }.getOrDefault("").lowercase()
        return cmd.contains("rm -rf") ||
            cmd.contains("rm -r") ||
            cmd.contains("mkfs") ||
            cmd.contains("dd if=") ||
            cmd.contains("git reset --hard") ||
            cmd.contains("git clean -fd") ||
            cmd.contains(":(){")
    }

    fun requiresUserApproval(toolName: String, argsJson: String, requireApprovalSetting: Boolean): Boolean {
        if (isDestructiveAction(toolName, argsJson)) return true
        if (!requireApprovalSetting) return false
        return toolName in setOf(
            "write_file",
            "edit_file",
            "apply_patch",
            "run_command",
            "run_tests",
            "git_commit"
        ) || toolName.startsWith("mcp__")
    }

    suspend fun preparePendingPreview(
        project: WorkspaceProjectEntity,
        toolName: String,
        argsJson: String
    ): PendingToolAction {
        val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
        return when (toolName) {
            "write_file" -> {
                val path = args.optString("path")
                val newContent = args.optString("content")
                val oldContent = storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path)
                    .getOrNull()?.content.orEmpty()
                PendingToolAction(
                    toolName = toolName,
                    argsJson = argsJson,
                    targetPath = path,
                    diffPreview = SyntaxHighlighter.computeUnifiedDiff(oldContent, newContent, path),
                    isDangerous = false
                )
            }
            "edit_file" -> {
                val path = args.optString("path")
                val oldSub = args.optString("old_text")
                val newSub = args.optString("new_text")
                val oldContent = storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path)
                    .getOrNull()?.content.orEmpty()
                val newContent = if (oldSub.isNotEmpty() && oldContent.contains(oldSub)) {
                    oldContent.replaceFirst(oldSub, newSub)
                } else oldContent
                PendingToolAction(
                    toolName = toolName,
                    argsJson = argsJson,
                    targetPath = path,
                    diffPreview = SyntaxHighlighter.computeUnifiedDiff(oldContent, newContent, path),
                    isDangerous = false
                )
            }
            "apply_patch" -> {
                val path = args.optString("path")
                val patch = args.optString("patch")
                val oldContent = storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path)
                    .getOrNull()?.content.orEmpty()
                val preview = applyUnifiedPatchText(oldContent, patch).fold(
                    onSuccess = { newContent -> SyntaxHighlighter.computeUnifiedDiff(oldContent, newContent, path) },
                    onFailure = { "Patch preview warning: ${it.message}\n\n$patch" }
                )
                PendingToolAction(
                    toolName = toolName,
                    argsJson = argsJson,
                    targetPath = path,
                    diffPreview = preview,
                    isDangerous = false
                )
            }
            "run_command", "run_tests" -> {
                val cmd = args.optString("command").ifBlank { "auto-detect test suite" }
                PendingToolAction(
                    toolName = toolName,
                    argsJson = argsJson,
                    targetPath = cmd,
                    diffPreview = "$ $cmd",
                    isDangerous = isDestructiveAction(toolName, argsJson) || cmd.contains("rm ") || cmd.contains("mv ")
                )
            }
            "git_commit" -> {
                val msg = args.optString("message")
                val diff = if (!project.isSafUri) {
                    gitManager.inspectRepo(File(project.rootUriOrPath)).workingDiff.take(1200)
                } else ""
                PendingToolAction(
                    toolName = toolName,
                    argsJson = argsJson,
                    targetPath = "git commit -m \"$msg\"",
                    diffPreview = diff.ifBlank { "Stage all workspace files and commit: $msg" },
                    isDangerous = false
                )
            }
            else -> PendingToolAction(toolName, argsJson, toolName, argsJson, isDangerous = false)
        }
    }

    suspend fun execute(
        project: WorkspaceProjectEntity,
        toolName: String,
        argsJson: String,
        mcpServers: List<McpServerEntity>,
        activeSecrets: List<String> = emptyList()
    ): String = withContext(Dispatchers.IO) {
        val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
        val rawResult = when {
            toolName == "list_files" -> {
                val rel = args.optString("path", "")
                val entries = storageBridge.listRootEntries(project.rootUriOrPath, project.isSafUri, rel)
                if (entries.isEmpty()) "(empty directory)"
                else entries.joinToString("\n") { e ->
                    val tag = if (e.isDirectory) "[DIR]" else "[FILE ${e.sizeBytes}B]"
                    "$tag ${e.relativePath}"
                }
            }
            toolName == "read_file" -> {
                val path = args.optString("path")
                storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path).fold(
                    onSuccess = { res ->
                        if (res.isTruncated) "${res.content}\n... [truncated at 512KB]" else res.content
                    },
                    onFailure = { "Error reading $path: ${it.message}" }
                )
            }
            toolName == "write_file" -> {
                val path = args.optString("path")
                val content = args.optString("content")
                storageBridge.writeTextFile(project.rootUriOrPath, project.isSafUri, path, content).fold(
                    onSuccess = { "Successfully wrote ${content.length} chars to $path" },
                    onFailure = { "Error writing $path: ${it.message}" }
                )
            }
            toolName == "edit_file" -> {
                val path = args.optString("path")
                val oldSub = args.optString("old_text")
                val newSub = args.optString("new_text")
                storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path).fold(
                    onSuccess = { current ->
                        if (!current.content.contains(oldSub)) {
                            "Error: old_text not found in $path"
                        } else {
                            val updated = current.content.replaceFirst(oldSub, newSub)
                            storageBridge.writeTextFile(project.rootUriOrPath, project.isSafUri, path, updated).fold(
                                onSuccess = { "Edited $path successfully." },
                                onFailure = { "Write error: ${it.message}" }
                            )
                        }
                    },
                    onFailure = { "Error reading $path: ${it.message}" }
                )
            }
            toolName == "apply_patch" -> {
                val path = args.optString("path")
                val patch = args.optString("patch")
                storageBridge.readTextFile(project.rootUriOrPath, project.isSafUri, path).fold(
                    onSuccess = { current ->
                        applyUnifiedPatchText(current.content, patch).fold(
                            onSuccess = { patched ->
                                storageBridge.writeTextFile(project.rootUriOrPath, project.isSafUri, path, patched).fold(
                                    onSuccess = { "Applied patch to $path successfully." },
                                    onFailure = { "Write error: ${it.message}" }
                                )
                            },
                            onFailure = { "Error applying patch to $path: ${it.message}" }
                        )
                    },
                    onFailure = { "Error reading $path: ${it.message}" }
                )
            }
            toolName == "search_files" -> {
                val q = args.optString("query")
                val matches = storageBridge.searchFiles(project.rootUriOrPath, project.isSafUri, q)
                if (matches.isEmpty()) "No files matched '$q'."
                else matches.joinToString("\n") { it.relativePath }
            }
            toolName == "run_command" -> {
                val cmd = args.optString("command")
                if (project.isSafUri) {
                    "Cannot execute POSIX shell directly inside a SAF content:// URI; switch to a local workspace directory."
                } else {
                    runShellCommand(File(project.rootUriOrPath), cmd)
                }
            }
            toolName == "run_tests" -> {
                if (project.isSafUri) {
                    "Cannot execute test runner inside a SAF content:// URI; switch to a local workspace directory."
                } else {
                    val wsDir = File(project.rootUriOrPath)
                    val explicit = args.optString("command").trim()
                    val cmd = explicit.ifBlank { detectTestCommand(wsDir) }
                    if (cmd == null) {
                        "No test runner detected (no pytest/package.json/build.gradle found)."
                    } else {
                        runShellCommand(wsDir, cmd)
                    }
                }
            }
            toolName == "git_status" -> {
                if (project.isSafUri) {
                    "Git inspection requires a local workspace path."
                } else {
                    val state = gitManager.inspectRepo(File(project.rootUriOrPath))
                    if (!state.isRepo) "Not a Git repository."
                    else "Branch: ${state.currentBranch}\nModified: ${state.modifiedFiles}\nUntracked: ${state.untrackedFiles}\nDiff:\n${state.workingDiff.take(2500)}"
                }
            }
            toolName == "git_commit" -> {
                val message = args.optString("message").trim()
                if (project.isSafUri) {
                    "Git commit requires a local workspace path."
                } else if (message.isBlank()) {
                    "Error: commit message must not be blank."
                } else {
                    gitManager.stageAllAndCommit(File(project.rootUriOrPath), message).fold(
                        onSuccess = { hash -> "Committed changes: $hash" },
                        onFailure = { "Error committing: ${it.message}" }
                    )
                }
            }
            toolName.startsWith("mcp__") -> {
                val parts = toolName.removePrefix("mcp__").split("__", limit = 2)
                val server = mcpServers.firstOrNull { it.id == parts.getOrNull(0) }
                val actualTool = parts.getOrNull(1).orEmpty()
                if (server == null) "MCP server not found."
                else mcpClient.callTool(server, actualTool, argsJson).fold(
                    onSuccess = { it },
                    onFailure = { "MCP call failed: ${it.message}" }
                )
            }
            else -> "Unknown tool: $toolName"
        }

        val safeResult = AiApiClient.redactSecrets(rawResult, activeSecrets)
        val safeTarget = AiApiClient.redactSecrets(
            args.optString("path", args.optString("command", project.name)),
            activeSecrets
        )
        repository.logAudit(
            actor = "AI_AGENT",
            action = toolName,
            target = safeTarget,
            status = if (safeResult.startsWith("Error")) "ERROR" else "SUCCESS",
            details = safeResult.take(240)
        )
        safeResult
    }

    fun applyUnifiedPatchText(original: String, patchText: String): Result<String> = runCatching {
        val patchLines = patchText.lines()
        val hasDiffHeaders = patchLines.any { it.startsWith("@@") || it.startsWith("-") || it.startsWith("+") }
        require(hasDiffHeaders) { "Invalid patch format (expected @@ hunks with +/- lines)" }

        val hunks = mutableListOf<Pair<List<String>, List<String>>>()
        var oldBlock = mutableListOf<String>()
        var newBlock = mutableListOf<String>()
        var inHunk = false

        fun flushHunk() {
            if (inHunk && (oldBlock.isNotEmpty() || newBlock.isNotEmpty())) {
                hunks.add(oldBlock.toList() to newBlock.toList())
                oldBlock = mutableListOf()
                newBlock = mutableListOf()
            }
        }

        for (line in patchLines) {
            when {
                line.startsWith("--- ") || line.startsWith("+++ ") -> Unit
                line.startsWith("@@") -> {
                    flushHunk()
                    inHunk = true
                }
                else -> {
                    if (!inHunk) inHunk = true
                    when {
                        line.startsWith("-") -> oldBlock.add(line.substring(1))
                        line.startsWith("+") -> newBlock.add(line.substring(1))
                        line.startsWith(" ") -> {
                            val content = line.substring(1)
                            oldBlock.add(content)
                            newBlock.add(content)
                        }
                    }
                }
            }
        }
        flushHunk()
        require(hunks.isNotEmpty()) { "No patch hunks found" }

        var result = original
        for ((oldLines, newLines) in hunks) {
            val oldChunk = oldLines.joinToString("\n")
            val newChunk = newLines.joinToString("\n")
            if (oldChunk.isEmpty()) {
                result = if (result.isEmpty()) newChunk else "$result\n$newChunk"
            } else {
                require(result.contains(oldChunk)) {
                    "Patch hunk target not found near: ${oldLines.firstOrNull()?.take(40)}"
                }
                result = result.replaceFirst(oldChunk, newChunk)
            }
        }
        result
    }

    private fun detectTestCommand(wsDir: File): String? {
        return when {
            File(wsDir, "pytest.ini").exists() || File(wsDir, "pyproject.toml").exists() ->
                "python3 -m pytest || pytest"
            wsDir.listFiles()?.any { it.name.startsWith("test_") && it.name.endsWith(".py") } == true ->
                "python3 -m unittest discover"
            File(wsDir, "package.json").exists() -> "npm test"
            File(wsDir, "build.gradle.kts").exists() || File(wsDir, "build.gradle").exists() ->
                "gradle test"
            else -> null
        }
    }

    private fun runShellCommand(cwd: File, cmd: String): String {
        return try {
            val (basePb, _) = userspaceRuntime.buildUserspaceProcessBuilder(cwd)
            val shBin = if (File("/system/bin/sh").exists()) "/system/bin/sh" else "/bin/sh"
            val pb = ProcessBuilder(shBin, "-c", cmd)
                .directory(cwd)
                .redirectErrorStream(true)
            pb.environment().putAll(basePb.environment())
            val proc = pb.start()
            val finished = proc.waitFor(25, TimeUnit.SECONDS)
            val out = proc.inputStream.bufferedReader().readText().take(8000)
            if (!finished) {
                proc.destroyForcibly()
                "$out\n[Timed out after 25s]"
            } else {
                "exit=${proc.exitValue()}\n$out"
            }
        } catch (e: Exception) {
            "Execution error: ${e.message}"
        }
    }
}
