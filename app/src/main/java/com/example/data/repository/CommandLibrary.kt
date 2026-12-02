package com.example.data.repository

data class CommandEntry(
    val command: String,
    val category: String,
    val summary: String,
    val example: String,
    val flags: List<Pair<String, String>>
)

object CommandLibraryCatalog {
    val entries: List<CommandEntry> = listOf(
        CommandEntry(
            command = "pkg",
            category = "Userspace",
            summary = "Vio/Termux APT package manager for \$PREFIX (filesDir/usr).",
            example = "pkg update && pkg install python",
            flags = listOf("update" to "Refresh APT Packages index", "search <q>" to "Search packages", "install <name>" to "Download & unpack .deb", "list-installed" to "List installed packages")
        ),
        CommandEntry(
            command = "saf",
            category = "Files",
            summary = "Inspect linked Android Storage Access Framework (SAF) folders from terminal.",
            example = "saf ls",
            flags = listOf("ls" to "List linked Android DocumentTree workspaces")
        ),
        CommandEntry(
            command = "ls",
            category = "Files",
            summary = "List directory contents with permissions, sizes, and timestamps.",
            example = "ls -la --color=auto",
            flags = listOf("-l" to "Long format", "-a" to "Include hidden dotfiles", "-h" to "Human-readable sizes")
        ),
        CommandEntry(
            command = "find",
            category = "Files",
            summary = "Search recursively for files and directories matching predicates.",
            example = "find . -maxdepth 3 -name \"*.py\"",
            flags = listOf("-name" to "Match filename pattern", "-type f" to "Files only", "-size +1M" to "Larger than 1MB")
        ),
        CommandEntry(
            command = "grep",
            category = "Search",
            summary = "Search text inside files using plain strings or regular expressions.",
            example = "grep -rn \"TODO\" src/",
            flags = listOf("-r" to "Recursive", "-n" to "Show line numbers", "-i" to "Case insensitive")
        ),
        CommandEntry(
            command = "tar",
            category = "Archives",
            summary = "Create or extract compressed .tar.gz / .tar.xz archives.",
            example = "tar -czvf backup.tar.gz ./project",
            flags = listOf("-c" to "Create", "-x" to "Extract", "-z" to "Gzip", "-J" to "XZ", "-v" to "Verbose")
        ),
        CommandEntry(
            command = "apt",
            category = "Debian/Ubuntu",
            summary = "Manage packages in Debian and Ubuntu distributions.",
            example = "apt update && apt install -y git python3",
            flags = listOf("update" to "Refresh package index", "upgrade" to "Upgrade packages", "install" to "Install package")
        ),
        CommandEntry(
            command = "apk",
            category = "Alpine",
            summary = "Lightweight package manager used by Alpine Linux.",
            example = "apk add --no-cache bash git python3 nodejs npm",
            flags = listOf("add" to "Install package", "del" to "Remove package", "--no-cache" to "Avoid local index cache")
        ),
        CommandEntry(
            command = "pacman",
            category = "Arch Linux",
            summary = "Package manager for Arch Linux ARM.",
            example = "pacman -Syu git base-devel python nodejs",
            flags = listOf("-Syu" to "Full system sync & upgrade", "-S" to "Install package", "-Rns" to "Remove with deps")
        ),
        CommandEntry(
            command = "git",
            category = "Git",
            summary = "Distributed version control system for tracking code changes.",
            example = "git status -sb && git diff --stat",
            flags = listOf("status" to "Working tree status", "commit -m" to "Record snapshot", "checkout -b" to "Create branch")
        ),
        CommandEntry(
            command = "python3",
            category = "Runtimes",
            summary = "Run Python scripts, virtual environments, and pip packages.",
            example = "python3 -m venv .venv && source .venv/bin/activate",
            flags = listOf("-m venv" to "Create virtual env", "-c" to "Inline expression", "--version" to "Print Python version")
        ),
        CommandEntry(
            command = "npm",
            category = "Node.js",
            summary = "Node Package Manager for JavaScript/TypeScript CLI tools and AI agents.",
            example = "npm install -g opencode-ai",
            flags = listOf("-g" to "Global install", "init -y" to "Create package.json", "run" to "Execute script")
        ),
        CommandEntry(
            command = "chmod",
            category = "Permissions",
            summary = "Modify POSIX read, write, and execute permissions on files.",
            example = "chmod +x deploy.sh",
            flags = listOf("+x" to "Make executable", "600" to "Owner read/write only", "-R" to "Recursive")
        ),
        CommandEntry(
            command = "curl",
            category = "Network",
            summary = "Transfer data from or to a server using HTTP/HTTPS.",
            example = "curl -sI https://api.github.com",
            flags = listOf("-s" to "Silent mode", "-I" to "Headers only", "-L" to "Follow redirects", "-o" to "Output file")
        )
    )
}
