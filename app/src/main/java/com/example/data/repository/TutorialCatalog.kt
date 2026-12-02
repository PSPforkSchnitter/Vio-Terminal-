package com.example.data.repository

data class TutorialLesson(
    val id: String,
    val category: String,
    val title: String,
    val difficulty: String,
    val estimatedMinutes: Int,
    val summary: String,
    val explanation: String,
    val steps: List<String>,
    val sampleCommand: String,
    val verificationHint: String,
    val expectedKeywords: List<String>,
    val commonMistakes: String
)

object TutorialCatalog {
    val categories = listOf(
        "All",
        "Linux Basics",
        "Terminal & Bash",
        "Files & SAF",
        "Distros",
        "Python & Node.js",
        "Git",
        "AI Agents",
        "MCP & Skills"
    )

    val lessons: List<TutorialLesson> = listOf(
        TutorialLesson(
            id = "tut-linux-basics",
            category = "Linux Basics",
            title = "Vio Userspace (\$PREFIX) on Android",
            difficulty = "Beginner",
            estimatedMinutes = 4,
            summary = "Understand how Vio Terminal creates a Termux-style \$PREFIX / \$HOME userspace directly on Android's kernel without PRoot.",
            explanation = "Android runs on the Linux kernel with Bionic libc and SELinux W^X restrictions. Vio Terminal initializes a standalone \$PREFIX (filesDir/usr) and \$HOME (filesDir/home) layout where packages, configs, and workspaces live natively—without needing a VM or PRoot.",
            steps = listOf(
                "1. Open the Packages tab to inspect your \$PREFIX, \$HOME, CPU ABI, and W^X execve status.",
                "2. Run `pkg update` in Terminal or tap Refresh Index to fetch the Termux APT package index.",
                "3. Run `uname -a && echo \$PREFIX` in Terminal to inspect the active environment."
            ),
            sampleCommand = "uname -a && pwd",
            verificationHint = "Run `uname -a` in the Terminal tab and verify output appears.",
            expectedKeywords = listOf("linux", "aarch64", "x86_64", "armv"),
            commonMistakes = "Confusing Android's `/system/bin/sh` with GNU `bash`. Vio Terminal transparently labels whether a session uses Native ELF, Userspace Bridge, or Optional PRoot."
        ),
        TutorialLesson(
            id = "tut-terminal-nav",
            category = "Terminal & Bash",
            title = "Terminal Navigation & Extra Keys",
            difficulty = "Beginner",
            estimatedMinutes = 5,
            summary = "Master pwd, ls, cd, Tab completion, and the hardware extra-key bar.",
            explanation = "The Terminal extra-key bar provides ESC, TAB, CTRL, ALT, and arrow keys that soft keyboards omit. Use Up/Down arrows for command history and TAB to autocomplete paths.",
            steps = listOf(
                "1. Open Terminal and tap `pwd` to see your current working directory.",
                "2. List all files including hidden dotfiles with `ls -la`.",
                "3. Use the Up arrow on the extra-key bar to recall your previous command."
            ),
            sampleCommand = "pwd && ls -la",
            verificationHint = "Execute `ls -la` inside Terminal.",
            expectedKeywords = listOf("drwx", "total", "."),
            commonMistakes = "Forgetting `-a` hides `.gitignore`, `.env`, and `.bashrc` files."
        ),
        TutorialLesson(
            id = "tut-bash-vars",
            category = "Terminal & Bash",
            title = "Bash Variables, PATH & Pipelines",
            difficulty = "Beginner",
            estimatedMinutes = 6,
            summary = "Inspect environment variables, chain commands with pipes, and redirect output.",
            explanation = "Environment variables configure where executables live (`PATH`), where your home folder is (`HOME`), and terminal capabilities (`TERM`). Pipes (`|`) feed stdout of one command into stdin of the next.",
            steps = listOf(
                "1. Print PATH using `echo \$PATH`.",
                "2. Count environment variables with `env | wc -l`.",
                "3. Create a greeting script and run it with `sh`."
            ),
            sampleCommand = "echo \"PATH=\$PATH\"",
            verificationHint = "Inspect your PATH environment variable in Terminal.",
            expectedKeywords = listOf("PATH="),
            commonMistakes = "Overwriting PATH instead of appending (`export PATH=\"\$PATH:/new/bin\"`) breaks standard commands."
        ),
        TutorialLesson(
            id = "tut-files-saf",
            category = "Files & SAF",
            title = "Working with Device Folders via SAF",
            difficulty = "Beginner",
            estimatedMinutes = 5,
            summary = "Safely mount Android folders using Storage Access Framework without broad storage permissions.",
            explanation = "Android's Storage Access Framework (SAF) lets you explicitly grant Vio Terminal read/write access to specific folders (like Documents/Projects) while protecting your private files.",
            steps = listOf(
                "1. Open the Workspace tab and tap 'Link Folder (SAF)'.",
                "2. Pick or create a folder on your device.",
                "3. Edit a file in the Code Editor and verify changes save directly to disk."
            ),
            sampleCommand = "ls -la",
            verificationHint = "Inspect files in the Workspace File Explorer.",
            expectedKeywords = listOf("README", "main"),
            commonMistakes = "Android blocks direct `/sdcard` POSIX access on Android 11+; always use SAF Document Trees for external folders."
        ),
        TutorialLesson(
            id = "tut-debian-apt",
            category = "Distros",
            title = "pkg & Optional Debian/Ubuntu PRoot",
            difficulty = "Intermediate",
            estimatedMinutes = 7,
            summary = "Manage native \$PREFIX packages with `pkg`, or optionally install Debian 13 / Ubuntu 24.04 rootfs environments.",
            explanation = "For everyday CLI work, use Vio's built-in `pkg` manager directly in \$PREFIX without PRoot. When you explicitly want a traditional `/etc` and `apt` rootfs tree, open Optional PRoot Distros inside the Packages tab to download and verify Debian 13 or Ubuntu 24.04.",
            steps = listOf(
                "1. Run `pkg update && pkg list-installed` in Terminal.",
                "2. Optionally expand 'Optional PRoot Linux Distros' in the Packages tab.",
                "3. Create a `.tar.gz` backup snapshot once configured."
            ),
            sampleCommand = "pkg list-installed",
            verificationHint = "Inspect packages in the Packages tab or run `pkg list-installed`.",
            expectedKeywords = listOf("pkg", "PREFIX", "installed"),
            commonMistakes = "Assuming PRoot is required for normal terminal work—Vio Terminal runs primarily in native \$PREFIX userspace."
        ),
        TutorialLesson(
            id = "tut-arch-alpine",
            category = "Distros",
            title = "Arch Linux ARM & Alpine apk",
            difficulty = "Intermediate",
            estimatedMinutes = 6,
            summary = "Compare lightweight musl-based Alpine (`apk`) with rolling-release Arch (`pacman`).",
            explanation = "Alpine Linux uses musl libc and BusyBox (~3.5 MB base), making it ideal for fast scripts. Arch Linux ARM uses glibc and `pacman` for bleeding-edge packages, but requires PRoot kernel version spoofing on older Android kernels.",
            steps = listOf(
                "1. Install Alpine Linux from Linux Manager (~3.5 MB).",
                "2. Inspect its extracted `/etc/alpine-release` inside the rootfs browser.",
                "3. Compare compatibility notes for Arch Linux ARM on your device ABI."
            ),
            sampleCommand = "echo \"Alpine uses apk; Arch uses pacman\"",
            verificationHint = "Compare distro status cards in Linux Manager.",
            expectedKeywords = listOf("apk", "pacman"),
            commonMistakes = "Trying to run x86_64 binaries on an ARM64 phone without QEMU user emulation."
        ),
        TutorialLesson(
            id = "tut-python-node",
            category = "Python & Node.js",
            title = "Python & Node.js Development Setup",
            difficulty = "Intermediate",
            estimatedMinutes = 8,
            summary = "Configure virtual environments, pip, npm, and project dependencies.",
            explanation = "Most AI coding CLIs (OpenCode, Claude Code, Codex, Gemini CLI) are distributed via `npm`, while Aider and ML utilities use Python `pip`/`venv`.",
            steps = listOf(
                "1. Open `main.py` in the Workspace Code Editor.",
                "2. Inspect syntax highlighting, line numbers, and code folding.",
                "3. Run `env` or inspect your Linux environment's PATH for `/usr/local/bin`."
            ),
            sampleCommand = "echo \"python3 --version && node --version\"",
            verificationHint = "Open and edit `main.py` in Workspace.",
            expectedKeywords = listOf("python3", "node"),
            commonMistakes = "Installing global npm packages without setting a writable prefix or PATH."
        ),
        TutorialLesson(
            id = "tut-git-workflow",
            category = "Git",
            title = "Git Init, Diff, Commit & GitHub",
            difficulty = "Intermediate",
            estimatedMinutes = 7,
            summary = "Track real code changes, review diffs, switch branches, and push to GitHub.",
            explanation = "Vio Terminal embeds a pure-JVM Git engine (JGit) that works directly on your Workspace directories—even offline! You can initialize repos, inspect unified diffs, commit snapshots, and connect a GitHub Personal Access Token.",
            steps = listOf(
                "1. Open Workspace -> Git panel.",
                "2. Tap 'Initialize Repo' on `vio-starter`.",
                "3. Stage files, inspect the diff, and create your first commit."
            ),
            sampleCommand = "echo \"Use Workspace -> Git for real JGit operations\"",
            verificationHint = "Initialize a Git repository and view status in Workspace -> Git.",
            expectedKeywords = listOf("Git", "JGit"),
            commonMistakes = "Committing `.env` or API keys! Always verify `.gitignore` before committing."
        ),
        TutorialLesson(
            id = "tut-ai-agents",
            category = "AI Agents",
            title = "OpenCode, Claude Code, Codex & Vio Shell",
            difficulty = "Intermediate",
            estimatedMinutes = 8,
            summary = "Run the Smart Installation Wizard for \$PREFIX and master Vio's native tool-calling AI Agent Shell.",
            explanation = "CLI coding agents like OpenCode, Claude Code, Codex CLI, and Gemini CLI target Vio Userspace (\$PREFIX) via Node.js or Python—no PRoot required. Vio's built-in **AI Agent Shell** also runs natively on Android with OpenAI, Gemini, Anthropic, DeepSeek, OpenRouter, or local Ollama, giving the model real workspace tools (`read_file`, `edit_file`, `run_command`) behind a Diff & Permission Gate.",
            steps = listOf(
                "1. Open Agents -> Agent Shell and configure an API Profile (or local Ollama).",
                "2. Test connection to verify your endpoint.",
                "3. Ask the agent to read `main.py` and propose an improvement, then review the Diff!"
            ),
            sampleCommand = "echo \"Agent Shell executes tool calls inside active workspace\"",
            verificationHint = "Open the Agents tab and run the OpenCode Installation Wizard or test an AI profile.",
            expectedKeywords = listOf("workspace", "Agent"),
            commonMistakes = "Enabling auto-approve for shell commands without reviewing diffs first."
        ),
        TutorialLesson(
            id = "tut-mcp-skills",
            category = "MCP & Skills",
            title = "MCP Servers, Skills & Custom Agents",
            difficulty = "Advanced",
            estimatedMinutes = 9,
            summary = "Connect Model Context Protocol servers and author reusable SKILL.md / AGENTS.md instructions.",
            explanation = "MCP exposes external tools (databases, search, docs, APIs) over HTTP JSON-RPC or stdio to your AI agent. Skills (`SKILL.md`, `AGENTS.md`, `CLAUDE.md`) inject modular coding conventions and workflows into your agent's system prompt.",
            steps = listOf(
                "1. Open Agents -> Extensions (MCP & Skills).",
                "2. Enable or create a custom `SKILL.md` instruction.",
                "3. Add an HTTP MCP server, test `tools/list`, and toggle individual tools."
            ),
            sampleCommand = "echo \"MCP JSON-RPC 2.0 + SKILL.md active\"",
            verificationHint = "Inspect MCP & Skills inside the Agents -> Extensions section.",
            expectedKeywords = listOf("MCP", "SKILL"),
            commonMistakes = "Leaving untrusted MCP tools enabled without checking their schema parameters."
        )
    )
}
