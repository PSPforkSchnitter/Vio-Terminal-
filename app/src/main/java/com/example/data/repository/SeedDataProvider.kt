package com.example.data.repository

import android.content.Context
import android.os.Build
import com.example.data.local.AiProviderProfileEntity
import com.example.data.local.InstalledAgentEntity
import com.example.data.local.LinuxEnvironmentEntity
import com.example.data.local.SkillEntity
import com.example.data.local.SnippetEntity
import com.example.data.local.WorkspaceProjectEntity
import java.io.File

object SeedDataProvider {

    fun deviceArchTag(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        return when {
            abi.contains("arm64") -> "arm64"
            abi.contains("x86_64") -> "amd64"
            abi.contains("armeabi") -> "armhf"
            else -> abi
        }
    }

    fun defaultEnvironments(context: Context): List<LinuxEnvironmentEntity> {
        val baseDir = File(context.filesDir, "linux")
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val alpineArch = if (abi.contains("x86_64")) "x86_64" else "aarch64"
        val lxcArch = if (abi.contains("x86_64")) "amd64" else "arm64"

        return listOf(
            LinuxEnvironmentEntity(
                id = "debian-13",
                name = "Debian 13 (Trixie)",
                distroKey = "debian",
                version = "13 Trixie",
                architecture = abi,
                rootfsUrl = "https://images.linuxcontainers.org/images/debian/trixie/$lxcArch/default/",
                sha256 = "Verified via LXC SHA256SUMS",
                packageManager = "apt",
                status = if (File(baseDir, "debian-13/bin/bash").exists() || File(baseDir, "debian-13/bin/sh").exists()) "READY" else "NOT_INSTALLED",
                installPath = File(baseDir, "debian-13").absolutePath,
                notes = "Primary recommended Linux environment. Full apt ecosystem, Python, Node.js, Git, OpenSSH, and build-essential."
            ),
            LinuxEnvironmentEntity(
                id = "ubuntu-24",
                name = "Ubuntu 24.04 LTS",
                distroKey = "ubuntu",
                version = "24.04 Noble",
                architecture = abi,
                rootfsUrl = "https://images.linuxcontainers.org/images/ubuntu/noble/$lxcArch/default/",
                sha256 = "Verified via LXC SHA256SUMS",
                packageManager = "apt",
                status = if (File(baseDir, "ubuntu-24/bin/bash").exists() || File(baseDir, "ubuntu-24/bin/sh").exists()) "READY" else "NOT_INSTALLED",
                installPath = File(baseDir, "ubuntu-24").absolutePath,
                notes = "Popular LTS distribution with wide PPA and developer toolchain support."
            ),
            LinuxEnvironmentEntity(
                id = "arch-arm",
                name = "Arch Linux ARM",
                distroKey = "arch",
                version = "Rolling",
                architecture = abi,
                rootfsUrl = if (abi.contains("arm64") || abi.contains("armeabi")) {
                    "https://fl.us.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
                } else {
                    "UNSUPPORTED_ARCH"
                },
                sha256 = "Verified via upstream .md5 / SHA-256",
                packageManager = "pacman",
                status = if (File(baseDir, "arch-arm/bin/bash").exists()) "READY" else "NOT_INSTALLED",
                installPath = File(baseDir, "arch-arm").absolutePath,
                notes = if (abi.contains("arm64")) {
                    "Experimental rolling release. Requires PRoot kernel release spoof (-k 4.14.0) for glibc/pacman compatibility."
                } else {
                    "Arch Linux ARM officially targets ARM64/ARMv7. Current device ABI ($abi) is incompatible."
                }
            ),
            LinuxEnvironmentEntity(
                id = "alpine-3",
                name = "Alpine Linux",
                distroKey = "alpine",
                version = "3.21.3",
                architecture = abi,
                rootfsUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/$alpineArch/alpine-minirootfs-3.21.3-$alpineArch.tar.gz",
                sha256 = "Verified via dl-cdn.alpinelinux.org",
                packageManager = "apk",
                status = if (File(baseDir, "alpine-3/bin/sh").exists()) "READY" else "NOT_INSTALLED",
                installPath = File(baseDir, "alpine-3").absolutePath,
                notes = "Ultra-lightweight (~3.5 MB) musl/BusyBox rootfs. Fast download and extraction; ideal for scripts and lightweight tooling."
            )
        )
    }

    fun defaultWorkspace(context: Context): WorkspaceProjectEntity {
        val sampleDir = File(context.filesDir, "workspaces/vio-starter").apply {
            if (!exists()) {
                mkdirs()
                File(this, "README.md").writeText(
                    """
                    # Vio Starter Project
                    
                    Welcome to **Vio Terminal** — your mobile Linux workspace, code editor, Git client, and AI coding platform.
                    
                    - Edit files in the **Code Editor** tab with syntax highlighting and line numbers.
                    - Attach any device folder via **Storage Access Framework (SAF)**.
                    - Run **Git** commits, diffs, and branches directly inside this workspace.
                    - Ask **Vio AI Agent** to inspect, edit, or analyze this project with explicit tool-call approvals.
                    """.trimIndent()
                )
                File(this, "main.py").writeText(
                    """
                    import json
                    from pathlib import Path
                    
                    def inspect_workspace(root: Path) -> dict:
                        files = [p.name for p in root.iterdir() if p.is_file()]
                        return {"workspace": root.name, "file_count": len(files), "files": files}
                    
                    if __name__ == "__main__":
                        print(json.dumps(inspect_workspace(Path(".")), indent=2))
                    """.trimIndent()
                )
                File(this, ".gitignore").writeText(".env\n*.log\n__pycache__/\nnode_modules/\n")
            }
        }
        return WorkspaceProjectEntity(
            id = "vio-starter",
            name = "vio-starter",
            rootUriOrPath = sampleDir.absolutePath,
            isSafUri = false,
            boundDistroId = "vio-userspace"
        )
    }

    fun defaultAiProfiles(): List<AiProviderProfileEntity> = listOf(
        AiProviderProfileEntity(
            id = "profile-gemini",
            name = "Google Gemini 2.5 Flash (Free Tier)",
            providerType = "GEMINI",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            modelId = "gemini-2.5-flash",
            contextWindow = 1000000,
            temperature = 0.2f,
            isDefault = true
        ),
        AiProviderProfileEntity(
            id = "profile-kilo-gateway",
            name = "Kilo Code Free Gateway",
            providerType = "OPENROUTER",
            baseUrl = "https://api.kilocode.ai/api/openrouter/chat/completions",
            modelId = "qwen/qwen3-coder:free",
            contextWindow = 131072,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-openrouter-free",
            name = "OpenRouter :free Coding",
            providerType = "OPENROUTER",
            baseUrl = "https://openrouter.ai/api/v1/chat/completions",
            modelId = "qwen/qwen3-coder:free",
            contextWindow = 131072,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-groq",
            name = "Groq Free Fast Tier",
            providerType = "CUSTOM",
            baseUrl = "https://api.groq.com/openai/v1/chat/completions",
            modelId = "llama-3.3-70b-versatile",
            contextWindow = 128000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-cerebras",
            name = "Cerebras Free Fast Tier",
            providerType = "CUSTOM",
            baseUrl = "https://api.cerebras.ai/v1/chat/completions",
            modelId = "qwen-3-32b",
            contextWindow = 65536,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-mistral",
            name = "Mistral Devstral Small (Free Tier)",
            providerType = "CUSTOM",
            baseUrl = "https://api.mistral.ai/v1/chat/completions",
            modelId = "devstral-small-2505",
            contextWindow = 128000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-github-models",
            name = "GitHub Models GPT-4.1 Mini (Free)",
            providerType = "CUSTOM",
            baseUrl = "https://models.github.ai/inference/chat/completions",
            modelId = "openai/gpt-4.1-mini",
            contextWindow = 128000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-local",
            name = "Local Ollama / OpenAI-Compatible",
            providerType = "CUSTOM",
            baseUrl = "http://127.0.0.1:11434/v1/chat/completions",
            modelId = "qwen2.5-coder:7b",
            contextWindow = 32768,
            temperature = 0.1f
        ),
        AiProviderProfileEntity(
            id = "profile-openai",
            name = "OpenAI GPT-4.1",
            providerType = "OPENAI",
            baseUrl = "https://api.openai.com/v1/chat/completions",
            modelId = "gpt-4.1",
            contextWindow = 128000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-anthropic",
            name = "Anthropic Claude Sonnet",
            providerType = "ANTHROPIC",
            baseUrl = "https://api.anthropic.com/v1/messages",
            modelId = "claude-sonnet-4-20250514",
            contextWindow = 200000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-deepseek",
            name = "DeepSeek Chat",
            providerType = "DEEPSEEK",
            baseUrl = "https://api.deepseek.com/chat/completions",
            modelId = "deepseek-chat",
            contextWindow = 64000,
            temperature = 0.2f
        ),
        AiProviderProfileEntity(
            id = "profile-openrouter",
            name = "OpenRouter Multi-Model",
            providerType = "OPENROUTER",
            baseUrl = "https://openrouter.ai/api/v1/chat/completions",
            modelId = "anthropic/claude-sonnet-4",
            contextWindow = 128000,
            temperature = 0.2f
        )
    )

    fun defaultInstalledAgents(): List<InstalledAgentEntity> = listOf(
        InstalledAgentEntity(
            id = "kilo-code",
            name = "Kilo Code CLI",
            packageName = "@kilocode/cli",
            commandName = "kilocode",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Open-source Kilo Code CLI (`npm install -g @kilocode/cli`). Supports free coding gateway models or BYOK OpenRouter/Gemini/Groq in Vio Native Agent Shell."
        ),
        InstalledAgentEntity(
            id = "opencode",
            name = "OpenCode",
            packageName = "opencode-ai",
            commandName = "opencode",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Open-source MIT coding agent (`pkg install nodejs && npm install -g opencode-ai`), or use Vio Native Agent Shell directly with free/local models."
        ),
        InstalledAgentEntity(
            id = "qwen-code",
            name = "Qwen Code CLI",
            packageName = "@qwen-code/qwen-code",
            commandName = "qwen",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Open-source Apache-2.0 terminal agent (`npm install -g @qwen-code/qwen-code`) with free Qwen OAuth daily quota or OpenRouter/Cerebras Qwen3 endpoints."
        ),
        InstalledAgentEntity(
            id = "goose",
            name = "Goose CLI",
            packageName = "goose-cli",
            commandName = "goose",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Block's open-source Apache-2.0 extensible MCP coding agent; integrates with Groq, Gemini, OpenRouter, and Ollama."
        ),
        InstalledAgentEntity(
            id = "gemini-cli",
            name = "Gemini CLI",
            packageName = "@google/gemini-cli",
            commandName = "gemini",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Apache-2.0 Google coding agent (`npm install -g @google/gemini-cli`) with generous free tier via Google login or AI Studio API key."
        ),
        InstalledAgentEntity(
            id = "aider",
            name = "Aider",
            packageName = "aider-chat",
            commandName = "aider",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Runs in Vio Userspace (\$PREFIX) via Python 3 + Git (`pip install aider-chat`). Works seamlessly with Vio Native Agent Shell + JGit."
        ),
        InstalledAgentEntity(
            id = "claude-code",
            name = "Claude Code",
            packageName = "@anthropic-ai/claude-code",
            commandName = "claude",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Runs directly in Vio Userspace (\$PREFIX) with Node.js 18+ (`npm install -g @anthropic-ai/claude-code`). No PRoot required."
        ),
        InstalledAgentEntity(
            id = "codex",
            name = "Codex CLI",
            packageName = "@openai/codex",
            commandName = "codex",
            distroId = "vio-userspace",
            status = "NOT_INSTALLED",
            compatibilityNote = "Runs in Vio Userspace (\$PREFIX) with Node.js 20+. Note: Linux Landlock sandbox may require `--ask-for-approval` under Android kernel restrictions."
        )
    )

    fun defaultSkills(): List<SkillEntity> = listOf(
        SkillEntity(
            id = "skill-clean-arch",
            name = "Clean Code & Diff Discipline",
            format = "SKILL_MD",
            description = "Enforces reading files before editing, minimal surgical diffs, and strict workspace path safety.",
            instructions = """
                ---
                name: clean-code-discipline
                ---
                1. Always call read_file or list_files before proposing edits.
                2. Never assume file contents or invent APIs.
                3. Keep edits minimal and explain why each change is needed.
                4. Never modify files outside the active workspace root.
            """.trimIndent(),
            enabled = true,
            isBuiltIn = true
        ),
        SkillEntity(
            id = "skill-linux-safety",
            name = "Linux Shell Safety",
            format = "AGENTS_MD",
            description = "Prevents destructive shell commands and requires dry-run verification before package or file removal.",
            instructions = """
                # AGENTS.md — Linux Safety Policy
                - Never execute `rm -rf /` or destructive wildcard deletes.
                - Always verify current working directory with `pwd` before file operations.
                - Prefer non-destructive flags (`--dry-run`, `git status`, `ls -la`) first.
            """.trimIndent(),
            enabled = true,
            isBuiltIn = true
        ),
        SkillEntity(
            id = "skill-git-commits",
            name = "Conventional Commits",
            format = "CLAUDE_MD",
            description = "Guides AI agents to format Git commits using feat/fix/chore/docs prefixes and concise scopes.",
            instructions = """
                # CLAUDE.md — Commit Standards
                Format all proposed commit messages using Conventional Commits:
                - feat(scope): new capability
                - fix(scope): bug fix
                - refactor(scope): code restructuring without behavior change
                - docs: documentation updates
            """.trimIndent(),
            enabled = false,
            isBuiltIn = true
        )
    )

    fun defaultSnippets(): List<SnippetEntity> = listOf(
        SnippetEntity(
            id = "snip-sys-info",
            title = "System & ABI Diagnostics",
            category = "Linux",
            language = "bash",
            code = "uname -a && getprop ro.product.cpu.abi && df -h .",
            description = "Check kernel version, device CPU ABI, and available storage."
        ),
        SnippetEntity(
            id = "snip-find-large",
            title = "Find Large Files (>5MB)",
            category = "Files",
            language = "bash",
            code = "find . -type f -size +5M -exec ls -lh {} +",
            description = "Locate large files inside the current workspace directory."
        ),
        SnippetEntity(
            id = "snip-git-clean-log",
            title = "Compact Git Graph",
            category = "Git",
            language = "bash",
            code = "git log --oneline --graph --decorate -n 15",
            description = "Display recent commits with branch topology."
        ),
        SnippetEntity(
            id = "snip-py-http",
            title = "Python Local HTTP Server",
            category = "Python",
            language = "python",
            code = "python3 -m http.server 8080 --bind 127.0.0.1",
            description = "Serve the current directory over localhost:8080."
        ),
        SnippetEntity(
            id = "snip-pkg-dev",
            title = "Vio Userspace pkg Setup",
            category = "Userspace",
            language = "bash",
            code = "pkg update && pkg install bash && pkg install python && pkg install git && pkg list-installed",
            description = "Refresh Termux APT index and unpack core CLI packages into \$PREFIX without PRoot."
        ),
        SnippetEntity(
            id = "snip-apt-dev",
            title = "Optional Debian PRoot Dev Setup",
            category = "Debian",
            language = "bash",
            code = "apt update && apt install -y git curl python3 python3-pip nodejs npm build-essential openssh-client",
            description = "Install core developer tools inside an optional Debian/Ubuntu PRoot environment."
        )
    )
}
