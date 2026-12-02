package com.example.domain.ai

import com.example.data.local.LinuxEnvironmentEntity
import com.example.domain.userspace.BinaryProbeStatus
import com.example.domain.userspace.UserspaceDiagnostics
import java.io.File

enum class AgentSupportLevel(val label: String) {
    SUPPORTED("SUPPORTED"),
    PARTIALLY_SUPPORTED("PARTIALLY SUPPORTED"),
    UNSUPPORTED("UNSUPPORTED")
}

enum class ToolPricingTier(val label: String) {
    FREE("Free / Generous Limits"),
    PAID("Paid API / Sub")
}

enum class ToolRuntimeDep {
    NONE,
    NODEJS,
    PYTHON_GIT,
    CURL_OR_PYTHON
}

data class DependencyCheckItem(
    val name: String,
    val satisfied: Boolean,
    val detail: String
)

data class QuickAiTool(
    val id: String,
    val name: String,
    val subtitle: String,
    val pricing: ToolPricingTier,
    val pricingDetail: String,
    val freeQuotaNote: String,
    val installPkgCommand: String?, // e.g. "pkg install nodejs" or null if built-in native
    val cliAgentId: String?,        // links to InstalledAgentEntity id if CLI
    val targetProfileId: String,    // links to AiProviderProfileEntity id in Agent Shell
    val runtimeDep: ToolRuntimeDep = ToolRuntimeDep.NONE,
    val modelSuggestions: List<String> = emptyList(),
    val opensTerminalDirectly: Boolean = false
) {
    fun evaluateSupport(diag: UserspaceDiagnostics): Pair<AgentSupportLevel, String> {
        return when {
            cliAgentId == null -> {
                AgentSupportLevel.SUPPORTED to "Runs natively inside Vio Agent Shell with real workspace file, patch, Git, test, and MCP tool calls (no ELF/PRoot required)."
            }
            diag.nativeElfExecutable -> {
                if (cliAgentId == "codex") {
                    AgentSupportLevel.PARTIALLY_SUPPORTED to "Native Node.js ELF executable; Codex Linux Landlock sandbox may require `--ask-for-approval` on Android kernels."
                } else {
                    AgentSupportLevel.SUPPORTED to "Native ELF execution active in \$PREFIX/bin."
                }
            }
            else -> {
                AgentSupportLevel.PARTIALLY_SUPPORTED to "Android ${diag.androidSdk} (targetSdk=${diag.targetSdk}) W^X blocks downloaded CLI ELF binaries without jniLibs; stages installer into \$HOME/bin & activates matching Vio Native Agent Shell."
            }
        }
    }

    fun evaluateDependencies(
        diag: UserspaceDiagnostics,
        installedPkgNames: Set<String>
    ): List<DependencyCheckItem> {
        val binDir = File(diag.layout.binDir)
        val probeMap = diag.toolProbes.associateBy { it.command }
        val list = mutableListOf(
            DependencyCheckItem(
                name = "Userspace (\$PREFIX)",
                satisfied = diag.prefixBootstrapped,
                detail = if (diag.prefixBootstrapped) diag.layout.prefixDir else "Not bootstrapped"
            )
        )
        when (runtimeDep) {
            ToolRuntimeDep.NONE -> {
                list.add(
                    DependencyCheckItem(
                        name = "Native Runtime",
                        satisfied = true,
                        detail = "Built-in Kotlin/OkHttp SSE + JGit (no external CLI required)"
                    )
                )
            }
            ToolRuntimeDep.NODEJS -> {
                val hasNodeFile = File(binDir, "node").exists() || File(binDir, "nodejs").exists() || "nodejs" in installedPkgNames
                val probe = probeMap["node"]
                val ok = probe?.status == BinaryProbeStatus.EXECUTABLE_VERIFIED
                list.add(
                    DependencyCheckItem(
                        name = "Node.js & npm",
                        satisfied = ok,
                        detail = when {
                            ok -> "Executable node in \$PREFIX/bin"
                            hasNodeFile -> "Unpacked in \$PREFIX/bin (W^X blocked exec; Native Agent Shell available)"
                            else -> "Missing — run `pkg install nodejs` or use Native Agent Shell"
                        }
                    )
                )
            }
            ToolRuntimeDep.PYTHON_GIT -> {
                val hasPy = File(binDir, "python3").exists() || "python" in installedPkgNames
                val pyExec = probeMap["python3"]?.status == BinaryProbeStatus.EXECUTABLE_VERIFIED
                list.add(
                    DependencyCheckItem(
                        name = "Python 3",
                        satisfied = pyExec,
                        detail = if (pyExec) "Executable python3" else if (hasPy) "Unpacked (W^X blocked)" else "Missing (`pkg install python`)"
                    )
                )
                list.add(
                    DependencyCheckItem(
                        name = "Git",
                        satisfied = true,
                        detail = "Embedded JGit always available; CLI git ${probeMap["git"]?.status?.name ?: "checked"}"
                    )
                )
            }
            ToolRuntimeDep.CURL_OR_PYTHON -> {
                val curlStatus = probeMap["curl"]?.status
                val ok = curlStatus == BinaryProbeStatus.EXECUTABLE_VERIFIED || curlStatus == BinaryProbeStatus.HOST_ANDROID_BIN
                list.add(
                    DependencyCheckItem(
                        name = "curl / installer",
                        satisfied = ok,
                        detail = probeMap["curl"]?.detail ?: "Install curl or use Native Agent Shell"
                    )
                )
            }
        }
        return list
    }
}

data class WizardStep(
    val number: Int,
    val title: String,
    val description: String,
    val commandPreview: String? = null,
    val passed: Boolean = true,
    val detail: String = ""
)

data class AgentInstallPlan(
    val agentId: String,
    val agentName: String,
    val sourceRepo: String,
    val installCommand: String,
    val verifyCommand: String,
    val supportLevel: AgentSupportLevel,
    val isCompatibleWithCurrentRuntime: Boolean,
    val steps: List<WizardStep>,
    val tutorialTitle: String,
    val tutorialSteps: List<String>
)

object AgentRegistry {

    val quickAiTools: List<QuickAiTool> = listOf(
        // FREE / GENEROUS FREE LIMITS & SMART MID-TIER MODELS
        QuickAiTool(
            id = "quick-kilo-code",
            name = "Kilo Code CLI & Free Gateway",
            subtitle = "Open-source agentic IDE/CLI (@kilocode/cli)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Open source Apache-2.0 + Kilo Gateway free tier models",
            freeQuotaNote = "Free coding models (qwen3-coder:free, kilo/auto) & BYOK",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "kilo-code",
            targetProfileId = "profile-kilo-gateway",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("qwen/qwen3-coder:free", "deepseek/deepseek-chat-v3-0324:free", "google/gemini-2.5-flash")
        ),
        QuickAiTool(
            id = "quick-opencode",
            name = "OpenCode CLI",
            subtitle = "Open-source MIT coding agent (opencode-ai)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free MIT client; pairs with OpenRouter :free, Groq, or Ollama",
            freeQuotaNote = "0 cost client; supports OpenRouter :free & local models",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "opencode",
            targetProfileId = "profile-openrouter-free",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("qwen/qwen3-coder:free", "deepseek/deepseek-r1:free", "meta-llama/llama-3.3-70b-instruct:free")
        ),
        QuickAiTool(
            id = "quick-qwen-code",
            name = "Qwen Code CLI",
            subtitle = "Alibaba Apache-2.0 coding CLI (@qwen-code/qwen-code)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free Qwen OAuth daily quota or Cerebras/OpenRouter Qwen3",
            freeQuotaNote = "Generous daily free Qwen3-Coder quota + Cerebras Qwen3-32B",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "qwen-code",
            targetProfileId = "profile-openrouter-free",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("qwen/qwen3-coder:free", "qwen-3-32b", "qwen2.5-coder:7b")
        ),
        QuickAiTool(
            id = "quick-gemini-cli",
            name = "Gemini CLI & Gemini 2.5 Flash",
            subtitle = "Apache-2.0 Google coding agent (@google/gemini-cli)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free tier via Google AI Studio API key or Google OAuth",
            freeQuotaNote = "Free tier up to 1,000 req/day (CLI) & Gemini 2.5 Flash/Lite API",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "gemini-cli",
            targetProfileId = "profile-gemini",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro")
        ),
        QuickAiTool(
            id = "quick-goose",
            name = "Goose CLI (Block)",
            subtitle = "Apache-2.0 extensible MCP coding agent",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "100% open-source MCP agent; works with Groq/Gemini/Ollama",
            freeQuotaNote = "Native MCP client; pairs cleanly with Groq Llama 3.3 70B",
            installPkgCommand = "pkg install curl",
            cliAgentId = "goose",
            targetProfileId = "profile-groq",
            runtimeDep = ToolRuntimeDep.CURL_OR_PYTHON,
            modelSuggestions = listOf("llama-3.3-70b-versatile", "qwen/qwen3-32b", "gemini-2.5-flash")
        ),
        QuickAiTool(
            id = "quick-aider",
            name = "Aider Pair Programmer",
            subtitle = "Open-source Python + Git coding agent (aider-chat)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free Apache-2.0 tool; pairs with Gemini Flash, Groq, or Ollama",
            freeQuotaNote = "Git-first edits; ideal with free mid-tier APIs & JGit",
            installPkgCommand = "pkg install python git",
            cliAgentId = "aider",
            targetProfileId = "profile-gemini",
            runtimeDep = ToolRuntimeDep.PYTHON_GIT,
            modelSuggestions = listOf("gemini-2.5-flash", "qwen/qwen3-coder:free", "qwen2.5-coder:7b")
        ),
        QuickAiTool(
            id = "quick-groq",
            name = "Groq Fast Mid-Tier Shell",
            subtitle = "Llama 3.3 70B & Qwen 3 32B (high free limits)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free Groq developer key — ultra-fast LPU inference",
            freeQuotaNote = "Generous daily tokens/RPM free tier; smart 32B–70B models",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-groq",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("llama-3.3-70b-versatile", "qwen/qwen3-32b", "llama-3.1-8b-instant")
        ),
        QuickAiTool(
            id = "quick-cerebras",
            name = "Cerebras Qwen 3 32B Shell",
            subtitle = "Ultra-fast ~1M free tokens/day mid-tier coding",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free Cerebras Cloud tier (1M tokens/day, ~2000 tok/s)",
            freeQuotaNote = "Smart Qwen 3 32B & Llama 3.3 70B with huge free quota",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-cerebras",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("qwen-3-32b", "llama-3.3-70b", "llama3.1-8b")
        ),
        QuickAiTool(
            id = "quick-mistral",
            name = "Mistral Devstral Small Shell",
            subtitle = "Agentic 24B SWE coding model (Experiment free tier)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free La Plateforme Experiment tier (phone verified)",
            freeQuotaNote = "Purpose-built for software engineering & tool calling",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-mistral",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("devstral-small-2505", "codestral-latest", "mistral-small-latest")
        ),
        QuickAiTool(
            id = "quick-github-models",
            name = "GitHub Models GPT-4.1 Mini",
            subtitle = "Free inference with your GitHub PAT",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free tier via GitHub `models:read` token",
            freeQuotaNote = "GPT-4.1-mini, Phi-4, and DeepSeek-V3 on GitHub free limits",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-github-models",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("openai/gpt-4.1-mini", "deepseek/DeepSeek-V3-0324", "microsoft/Phi-4")
        ),
        QuickAiTool(
            id = "quick-openrouter-free",
            name = "OpenRouter :free Models",
            subtitle = "Free Qwen3-Coder, DeepSeek R1 & Llama 3.3 (:free)",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free OpenRouter `:free` model routing (50–1000 req/day)",
            freeQuotaNote = "Zero-cost `:free` endpoints with one OpenAI-compat key",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-openrouter-free",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("qwen/qwen3-coder:free", "deepseek/deepseek-r1-0528:free", "meta-llama/llama-3.3-70b-instruct:free")
        ),
        QuickAiTool(
            id = "quick-ollama",
            name = "Local Ollama / OpenAI-Compat",
            subtitle = "100% Free offline/local LLM endpoint",
            pricing = ToolPricingTier.FREE,
            pricingDetail = "Free local inference (localhost:11434) — no API billing",
            freeQuotaNote = "Unlimited offline/LAN tokens with Qwen2.5-Coder / DeepSeek-R1",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-local",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("qwen2.5-coder:7b", "qwen3:8b", "deepseek-r1:8b")
        ),
        // PAID / COMMERCIAL
        QuickAiTool(
            id = "quick-claude-code",
            name = "Claude Code",
            subtitle = "Anthropic terminal coding agent (@anthropic-ai/claude-code)",
            pricing = ToolPricingTier.PAID,
            pricingDetail = "Requires paid Anthropic API credits or Claude Pro/Max",
            freeQuotaNote = "Paid Anthropic billing",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "claude-code",
            targetProfileId = "profile-anthropic",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("claude-sonnet-4-20250514", "claude-3-5-haiku-20241022")
        ),
        QuickAiTool(
            id = "quick-codex",
            name = "OpenAI Codex CLI",
            subtitle = "OpenAI terminal coding agent (@openai/codex)",
            pricing = ToolPricingTier.PAID,
            pricingDetail = "Requires paid OpenAI API key or ChatGPT Plus/Pro",
            freeQuotaNote = "Paid OpenAI billing",
            installPkgCommand = "pkg install nodejs",
            cliAgentId = "codex",
            targetProfileId = "profile-openai",
            runtimeDep = ToolRuntimeDep.NODEJS,
            modelSuggestions = listOf("gpt-4.1", "gpt-4.1-mini", "o4-mini")
        ),
        QuickAiTool(
            id = "quick-gpt41",
            name = "OpenAI GPT-4.1 Shell",
            subtitle = "Direct native Vio tool-calling workspace agent",
            pricing = ToolPricingTier.PAID,
            pricingDetail = "Paid OpenAI API key; full diff/edit/command execution",
            freeQuotaNote = "Paid OpenAI billing",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-openai",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("gpt-4.1", "gpt-4.1-mini")
        ),
        QuickAiTool(
            id = "quick-deepseek",
            name = "DeepSeek Chat Shell",
            subtitle = "Low-cost coding model in native Agent Shell",
            pricing = ToolPricingTier.PAID,
            pricingDetail = "Paid DeepSeek API key (~$0.27/M input tokens)",
            freeQuotaNote = "Pay-as-you-go DeepSeek billing",
            installPkgCommand = null,
            cliAgentId = null,
            targetProfileId = "profile-deepseek",
            runtimeDep = ToolRuntimeDep.NONE,
            modelSuggestions = listOf("deepseek-chat", "deepseek-reasoner")
        )
    )

    fun buildInstallPlan(
        agentId: String,
        optionalEnv: LinuxEnvironmentEntity?,
        userspace: UserspaceDiagnostics
    ): AgentInstallPlan {
        val binDir = File(userspace.layout.binDir)
        val hasNode = File(binDir, "node").exists() || File(binDir, "nodejs").exists()
        val hasPython = File(binDir, "python3").exists() || File(binDir, "python").exists()
        val freeMb = userspace.freeStorageBytes / (1024 * 1024)
        val nativeExec = userspace.nativeElfExecutable

        return when (agentId) {
            "kilo-code" -> makePlan(
                agentId = "kilo-code",
                agentName = "Kilo Code CLI",
                sourceRepo = "https://github.com/Kilo-Org/kilocode (npm: @kilocode/cli)",
                installCommand = "pkg install nodejs && npm install -g @kilocode/cli",
                verifyCommand = "kilocode --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Kilo Code CLI & Free Gateway",
                tutorialSteps = listOf(
                    "Connect a free Kilo Gateway, OpenRouter :free, or Google Gemini 2.5 Flash key in the Quick Dock.",
                    "If Node ELF execution is active on your device, run `kilocode` inside \$PREFIX.",
                    "Otherwise Vio Native Agent Shell handles read/patch/diff/command/Git/MCP tool loops natively."
                )
            )
            "opencode" -> makePlan(
                agentId = "opencode",
                agentName = "OpenCode",
                sourceRepo = "https://github.com/sst/opencode (npm: opencode-ai)",
                installCommand = "pkg install nodejs && npm install -g opencode-ai",
                verifyCommand = "opencode --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "OpenCode in Vio Userspace (\$PREFIX)",
                tutorialSteps = listOf(
                    "Open a project folder in Workspace.",
                    "If native ELF binaries are executable on your device, run `opencode` inside \$PREFIX.",
                    "Otherwise use Vio's built-in Native AI Agent Shell directly with OpenRouter :free, Groq, Cerebras, or Gemini!"
                )
            )
            "qwen-code" -> makePlan(
                agentId = "qwen-code",
                agentName = "Qwen Code CLI",
                sourceRepo = "https://github.com/QwenLM/qwen-code (npm: @qwen-code/qwen-code)",
                installCommand = "pkg install nodejs && npm install -g @qwen-code/qwen-code",
                verifyCommand = "qwen --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Qwen Code CLI & Qwen3 Free Endpoints",
                tutorialSteps = listOf(
                    "Use `qwen` inside \$PREFIX when Node ELF execution is active, or select Cerebras Qwen 3 32B / OpenRouter `qwen/qwen3-coder:free` in Native Agent Shell."
                )
            )
            "goose" -> makePlan(
                agentId = "goose",
                agentName = "Goose CLI",
                sourceRepo = "https://github.com/block/goose",
                installCommand = "pkg install curl && curl -fsSL https://github.com/block/goose/releases/download/stable/download_cli.sh | bash",
                verifyCommand = "goose --version",
                requiresNode = false,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Goose MCP Coding Agent",
                tutorialSteps = listOf(
                    "Goose supports MCP servers and free Groq / Gemini / Ollama models.",
                    "Configure MCP endpoints in Agents -> MCP & Skills to give Vio Native Agent Shell identical tool extensibility."
                )
            )
            "claude-code" -> makePlan(
                agentId = "claude-code",
                agentName = "Claude Code",
                sourceRepo = "https://www.npmjs.com/package/@anthropic-ai/claude-code",
                installCommand = "pkg install nodejs && npm install -g @anthropic-ai/claude-code",
                verifyCommand = "claude --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Claude Code Guide & Native Agent Shell",
                tutorialSteps = listOf(
                    "Configure your `ANTHROPIC_API_KEY`.",
                    "Run `claude` in Vio Userspace when Node.js ELF execution is active, or select 'Anthropic Claude Sonnet' in Vio Native Agent Shell right now."
                )
            )
            "codex" -> makePlan(
                agentId = "codex",
                agentName = "Codex CLI",
                sourceRepo = "https://github.com/openai/codex (npm: @openai/codex)",
                installCommand = "pkg install nodejs && npm install -g @openai/codex",
                verifyCommand = "codex --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Codex CLI in Vio Userspace",
                tutorialSteps = listOf(
                    "Codex's Landlock Linux sandbox may require `--ask-for-approval` under Android SELinux.",
                    "Or select 'OpenAI GPT-4.1' or 'GitHub Models GPT-4.1 Mini' in Vio Native Agent Shell for full workspace tool calling with Diff approvals."
                )
            )
            "gemini-cli" -> makePlan(
                agentId = "gemini-cli",
                agentName = "Gemini CLI",
                sourceRepo = "https://github.com/google-gemini/gemini-cli (npm: @google/gemini-cli)",
                installCommand = "pkg install nodejs && npm install -g @google/gemini-cli",
                verifyCommand = "gemini --version",
                requiresNode = true,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Gemini CLI & Vio Gemini Agent",
                tutorialSteps = listOf(
                    "Set `GEMINI_API_KEY`.",
                    "Run `gemini` inside \$PREFIX or choose 'Google Gemini 2.5 Flash (Free Tier)' in Vio Native Agent Shell."
                )
            )
            else -> makePlan(
                agentId = "aider",
                agentName = "Aider",
                sourceRepo = "https://github.com/Aider-AI/aider (pip: aider-chat)",
                installCommand = "pkg install python git && pip install aider-chat",
                verifyCommand = "aider --version",
                requiresNode = false,
                userspace = userspace,
                optionalEnv = optionalEnv,
                hasNode = hasNode,
                hasPython = hasPython,
                freeMb = freeMb,
                nativeExec = nativeExec,
                tutorialTitle = "Aider AI Pair Programmer",
                tutorialSteps = listOf(
                    "Initialize Git in Workspace (embedded JGit works offline without PRoot).",
                    "Run `aider` in \$PREFIX Python, or use Vio Native Agent Shell + Git Manager."
                )
            )
        }
    }

    private fun makePlan(
        agentId: String,
        agentName: String,
        sourceRepo: String,
        installCommand: String,
        verifyCommand: String,
        requiresNode: Boolean,
        userspace: UserspaceDiagnostics,
        optionalEnv: LinuxEnvironmentEntity?,
        hasNode: Boolean,
        hasPython: Boolean,
        freeMb: Long,
        nativeExec: Boolean,
        tutorialTitle: String,
        tutorialSteps: List<String>
    ): AgentInstallPlan {
        val depName = if (requiresNode) "Node.js & npm in \$PREFIX" else "Python 3 & Git in \$PREFIX"
        val depPresent = if (requiresNode) hasNode else hasPython
        val depPkgCmd = if (requiresNode) "pkg install nodejs" else "pkg install python git"

        val supportLevel = when {
            !nativeExec -> AgentSupportLevel.PARTIALLY_SUPPORTED
            agentId == "codex" -> AgentSupportLevel.PARTIALLY_SUPPORTED
            else -> AgentSupportLevel.SUPPORTED
        }

        val steps = listOf(
            WizardStep(1, "Check Vio Userspace (\$PREFIX)", "Native Android userspace at ${userspace.layout.prefixDir}", null, userspace.prefixBootstrapped, "Bootstrapped without PRoot."),
            WizardStep(2, "Check ARM64 / Device ABI", "Primary ABI: ${userspace.primaryAbi}", null, userspace.primaryAbi.contains("arm64") || userspace.primaryAbi.contains("x86_64"), "64-bit native ABI verified."),
            WizardStep(3, "Check $depName", "Checks \$PREFIX/bin for runtime binaries", depPkgCmd, depPresent, if (depPresent) "$depName unpacked in \$PREFIX/bin" else "Run `$depPkgCmd` in Terminal or Packages tab."),
            WizardStep(4, "Check Free Storage", "Available: $freeMb MB", null, freeMb > 200, if (freeMb > 200) "Sufficient storage." else "Low storage warning."),
            WizardStep(5, "Verify Trusted Source", "Official registry: $sourceRepo", installCommand, true, "Trusted upstream package."),
            WizardStep(6, "Native ELF Execution Probe (W^X)", "Tests execve() in \$PREFIX/bin (no PRoot needed)", null, nativeExec, if (nativeExec) "Direct native ELF execution permitted!" else "Android ${userspace.androidSdk} (targetSdk=${userspace.targetSdk}) W^X blocks execve() on unpacked binaries without jniLibs. Vio Native Agent Shell works directly without ELF execution."),
            WizardStep(7, "Optional PRoot Fallback", "Optional guest distro: ${optionalEnv?.name ?: "None needed"}", null, true, "PRoot is strictly optional."),
            WizardStep(8, "Stage Installer Script", "Writes reproducible installer into \$HOME/bin", installCommand, true, "Ready for confirmation."),
            WizardStep(9, "Verify Command", "Checks binary or wrapper", verifyCommand, nativeExec, "Ready to verify."),
            WizardStep(10, "Configure API & Tutorial", "Bind API key and launch guide", null, true, "Opens interactive guide.")
        )

        return AgentInstallPlan(
            agentId = agentId,
            agentName = agentName,
            sourceRepo = sourceRepo,
            installCommand = installCommand,
            verifyCommand = verifyCommand,
            supportLevel = supportLevel,
            isCompatibleWithCurrentRuntime = nativeExec,
            steps = steps,
            tutorialTitle = tutorialTitle,
            tutorialSteps = tutorialSteps
        )
    }

    fun explainErrorOffline(stderr: String, exitCode: Int?): String {
        val lower = stderr.lowercase()
        return buildString {
            appendLine("Exit Code: ${exitCode ?: "unknown"}")
            when {
                "permission denied" in lower -> {
                    appendLine("Cause: Android SELinux W^X blocked executing a binary from writable app storage, or path lacks write access.")
                    appendLine("Fix: Work inside \$HOME or a linked SAF folder. For native binaries on Android 10+ (targetSdk>=29), executables must be packaged in APK jniLibs/*.so, or run via Vio's built-in `pkg` / `git` / Native AI Agent Shell.")
                }
                "not found" in lower || exitCode == 127 -> {
                    appendLine("Cause: Command not found in \$PREFIX/bin or /system/bin.")
                    appendLine("Fix: Run `pkg search <name>` or `pkg update` in Terminal, or check `echo \$PATH`.")
                }
                "no such file or directory" in lower -> {
                    appendLine("Cause: Path does not exist relative to your current directory.")
                    appendLine("Fix: Run `pwd` and `ls -la` to check exact path.")
                }
                else -> {
                    appendLine("Diagnostic: Non-zero exit indicates invalid arguments, missing runtime library, or network error.")
                    appendLine("Tip: Configure an AI Provider Profile in Agents -> Agent Shell for context-aware error analysis.")
                }
            }
        }.trim()
    }
}
