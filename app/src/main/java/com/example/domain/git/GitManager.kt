package com.example.domain.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.lib.BranchConfig
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GitRepoState(
    val isRepo: Boolean,
    val currentBranch: String = "",
    val branches: List<String> = emptyList(),
    val modifiedFiles: List<String> = emptyList(),
    val untrackedFiles: List<String> = emptyList(),
    val stagedFiles: List<String> = emptyList(),
    val recentCommits: List<GitCommitItem> = emptyList(),
    val workingDiff: String = "",
    val remoteUrl: String = ""
)

data class GitCommitItem(
    val shortHash: String,
    val message: String,
    val author: String,
    val dateFormatted: String
)

class GitManager {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    suspend fun inspectRepo(projectDir: File): GitRepoState = withContext(Dispatchers.IO) {
        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) return@withContext GitRepoState(isRepo = false)

        runCatching {
            Git.open(projectDir).use { git ->
                val repo = git.repository
                val branch = repo.branch ?: "main"
                val status = git.status().call()
                val branchList = git.branchList().call().map { it.name.removePrefix("refs/heads/") }

                val commits = mutableListOf<GitCommitItem>()
                runCatching {
                    git.log().setMaxCount(20).call().forEach { rev: RevCommit ->
                        commits.add(
                            GitCommitItem(
                                shortHash = rev.name.take(7),
                                message = rev.shortMessage,
                                author = rev.authorIdent?.name ?: "user",
                                dateFormatted = dateFmt.format(Date(rev.commitTime * 1000L))
                            )
                        )
                    }
                }

                val diffOut = ByteArrayOutputStream()
                runCatching {
                    DiffFormatter(diffOut).use { df ->
                        df.setRepository(repo)
                        git.diff().setOutputStream(diffOut).call()
                    }
                }

                val remote = repo.config.getString("remote", "origin", "url").orEmpty()

                GitRepoState(
                    isRepo = true,
                    currentBranch = branch,
                    branches = branchList,
                    modifiedFiles = status.modified.toList() + status.changed.toList(),
                    untrackedFiles = status.untracked.toList(),
                    stagedFiles = status.added.toList() + status.changed.toList(),
                    recentCommits = commits,
                    workingDiff = diffOut.toString(Charsets.UTF_8.name()).take(12_000),
                    remoteUrl = remote
                )
            }
        }.getOrElse {
            GitRepoState(isRepo = false)
        }
    }

    suspend fun initRepo(projectDir: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            Git.init().setDirectory(projectDir).call().use {
                "Initialized Git repository in ${projectDir.name}"
            }
        }
    }

    suspend fun cloneRepo(remoteUrl: String, destDir: File, token: String = ""): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cmd = Git.cloneRepository()
                .setURI(remoteUrl)
                .setDirectory(destDir)
            if (token.isNotBlank()) {
                cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", token))
            }
            cmd.call().use {
                "Cloned $remoteUrl into ${destDir.name}"
            }
        }
    }

    suspend fun stagePath(projectDir: File, pattern: String = "."): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val pat = pattern.trim().ifBlank { "." }
            Git.open(projectDir).use { git ->
                git.add().addFilepattern(pat).call()
                "Staged '$pat'"
            }
        }
    }

    suspend fun stageAllAndCommit(
        projectDir: File,
        message: String,
        authorName: String = "Vio Developer",
        authorEmail: String = "dev@vioterminal.local"
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(message.isNotBlank()) { "Commit message cannot be empty" }
            Git.open(projectDir).use { git ->
                git.add().addFilepattern(".").call()
                val rev = git.commit()
                    .setMessage(message)
                    .setAuthor(authorName, authorEmail)
                    .call()
                "Committed ${rev.name.take(7)}: ${rev.shortMessage}"
            }
        }
    }

    suspend fun createOrCheckoutBranch(projectDir: File, branchName: String, createNew: Boolean): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(branchName.isNotBlank()) { "Branch name cannot be empty" }
            Git.open(projectDir).use { git ->
                git.checkout()
                    .setCreateBranch(createNew)
                    .setName(branchName)
                    .call()
                "Switched to branch $branchName"
            }
        }
    }

    suspend fun setRemoteOrigin(projectDir: File, url: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            Git.open(projectDir).use { git ->
                val cfg = git.repository.config
                cfg.setString("remote", "origin", "url", url)
                cfg.setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
                cfg.save()
            }
            Unit
        }
    }

    suspend fun pull(projectDir: File, token: String = ""): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            Git.open(projectDir).use { git ->
                val cmd = git.pull()
                if (token.isNotBlank()) {
                    cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", token))
                }
                val res = cmd.call()
                if (res.isSuccessful) "Pull successful (${res.mergeResult?.mergeStatus ?: "up to date"})"
                else "Pull finished with status: ${res.mergeResult?.mergeStatus}"
            }
        }
    }

    suspend fun push(projectDir: File, token: String = ""): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            Git.open(projectDir).use { git ->
                val cmd = git.push()
                if (token.isNotBlank()) {
                    cmd.setCredentialsProvider(UsernamePasswordCredentialsProvider("x-access-token", token))
                }
                val results = cmd.call()
                val summary = results.joinToString("; ") { r ->
                    r.remoteUpdates.joinToString(", ") { "${it.remoteName}: ${it.status}" }
                }
                summary.ifBlank { "Push completed" }
            }
        }
    }
}
