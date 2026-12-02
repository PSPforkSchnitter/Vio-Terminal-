package com.example.domain.files

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class WorkspaceEntry(
    val id: String, // absolute path or document Uri string
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val isSaf: Boolean
)

data class ReadFileResult(
    val content: String,
    val totalBytes: Long,
    val isTruncated: Boolean,
    val lineCount: Int
)

data class ProjectAnalysisSummary(
    val totalFiles: Int,
    val totalDirectories: Int,
    val totalSizeBytes: Long,
    val languageCounts: Map<String, Int>,
    val todoCount: Int,
    val largeFiles: List<Pair<String, Long>>,
    val hasGitRepo: Boolean,
    val hasGitIgnore: Boolean,
    val manifestsDetected: List<String>
)

enum class FileSortMode { NAME_ASC, SIZE_DESC, MODIFIED_DESC, TYPE }

class StorageBridge(private val context: Context) {

    fun listRootEntries(
        rootUriOrPath: String,
        isSaf: Boolean,
        subRelativePath: String = "",
        sortMode: FileSortMode = FileSortMode.TYPE
    ): List<WorkspaceEntry> {
        val raw = if (isSaf) {
            listSafEntries(rootUriOrPath, subRelativePath)
        } else {
            listLocalEntries(rootUriOrPath, subRelativePath)
        }
        return when (sortMode) {
            FileSortMode.NAME_ASC -> raw.sortedBy { it.name.lowercase() }
            FileSortMode.SIZE_DESC -> raw.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenByDescending { it.sizeBytes })
            FileSortMode.MODIFIED_DESC -> raw.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenByDescending { it.lastModified })
            FileSortMode.TYPE -> raw.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    private fun listLocalEntries(rootPath: String, subPath: String): List<WorkspaceEntry> {
        val rootDir = File(rootPath)
        val targetDir = resolveLocalSafe(rootDir, subPath) ?: return emptyList()
        val children = targetDir.listFiles() ?: return emptyList()
        return children.map { file ->
            val rel = file.relativeTo(rootDir).path.replace(File.separatorChar, '/')
            WorkspaceEntry(
                id = file.absolutePath,
                name = file.name,
                relativePath = rel,
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isFile) file.length() else 0L,
                lastModified = file.lastModified(),
                isSaf = false
            )
        }
    }

    private fun listSafEntries(rootUriStr: String, subPath: String): List<WorkspaceEntry> {
        val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriStr)) ?: return emptyList()
        val targetDoc = resolveSafDir(rootDoc, subPath) ?: return emptyList()
        return targetDoc.listFiles().mapNotNull { doc ->
            val name = doc.name ?: return@mapNotNull null
            val rel = if (subPath.isBlank()) name else "$subPath/$name"
            WorkspaceEntry(
                id = doc.uri.toString(),
                name = name,
                relativePath = rel,
                isDirectory = doc.isDirectory,
                sizeBytes = doc.length(),
                lastModified = doc.lastModified(),
                isSaf = true
            )
        }
    }

    suspend fun readTextFile(
        rootUriOrPath: String,
        isSaf: Boolean,
        relativePath: String,
        maxBytes: Int = 512 * 1024
    ): Result<ReadFileResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (isSaf) {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                    ?: throw IllegalStateException("SAF folder unavailable")
                val doc = resolveSafNode(rootDoc, relativePath)
                    ?: throw IllegalStateException("File not found: $relativePath")
                val total = doc.length()
                val text = context.contentResolver.openInputStream(doc.uri)?.use { stream ->
                    readBoundedUtf8(stream, maxBytes)
                } ?: ""
                ReadFileResult(
                    content = text,
                    totalBytes = total,
                    isTruncated = total > maxBytes,
                    lineCount = text.lines().size
                )
            } else {
                val file = resolveLocalSafe(File(rootUriOrPath), relativePath)
                    ?: throw SecurityException("Path outside workspace: $relativePath")
                if (!file.exists() || !file.isFile) throw IllegalStateException("File not found: $relativePath")
                val total = file.length()
                val text = file.inputStream().use { stream ->
                    readBoundedUtf8(stream, maxBytes)
                }
                ReadFileResult(
                    content = text,
                    totalBytes = total,
                    isTruncated = total > maxBytes,
                    lineCount = text.lines().size
                )
            }
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Int): String {
        val baos = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val toRead = minOf(chunk.size, remaining)
            val r = stream.read(chunk, 0, toRead)
            if (r <= 0) break
            baos.write(chunk, 0, r)
            remaining -= r
        }
        return baos.toString(Charsets.UTF_8.name())
    }

    suspend fun writeTextFile(
        rootUriOrPath: String,
        isSaf: Boolean,
        relativePath: String,
        content: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isSaf) {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                    ?: throw IllegalStateException("SAF folder unavailable")
                val doc = ensureSafFile(rootDoc, relativePath)
                    ?: throw IllegalStateException("Cannot create SAF file: $relativePath")
                context.contentResolver.openOutputStream(doc.uri, "wt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Cannot open output stream")
            } else {
                val file = resolveLocalSafe(File(rootUriOrPath), relativePath)
                    ?: throw SecurityException("Blocked path outside workspace: $relativePath")
                file.parentFile?.mkdirs()
                file.writeText(content, Charsets.UTF_8)
            }
            Unit
        }
    }

    suspend fun createFileOrDir(
        rootUriOrPath: String,
        isSaf: Boolean,
        relativePath: String,
        isDirectory: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isSaf) {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                    ?: throw IllegalStateException("SAF folder unavailable")
                if (isDirectory) {
                    ensureSafDir(rootDoc, relativePath) ?: throw IllegalStateException("Cannot create dir")
                } else {
                    ensureSafFile(rootDoc, relativePath) ?: throw IllegalStateException("Cannot create file")
                }
            } else {
                val file = resolveLocalSafe(File(rootUriOrPath), relativePath)
                    ?: throw SecurityException("Blocked path outside workspace")
                if (isDirectory) file.mkdirs() else {
                    file.parentFile?.mkdirs()
                    file.createNewFile()
                }
            }
            Unit
        }
    }

    suspend fun renameEntry(
        rootUriOrPath: String,
        isSaf: Boolean,
        relativePath: String,
        newName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(newName.isNotBlank() && !newName.contains('/') && !newName.contains("..")) {
                "Invalid filename"
            }
            if (isSaf) {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                    ?: throw IllegalStateException("SAF folder unavailable")
                val node = resolveSafNode(rootDoc, relativePath)
                    ?: throw IllegalStateException("Target not found")
                if (!node.renameTo(newName)) throw IllegalStateException("SAF rename failed")
            } else {
                val root = File(rootUriOrPath)
                val src = resolveLocalSafe(root, relativePath) ?: throw SecurityException("Invalid path")
                val dst = File(src.parentFile, newName)
                if (!src.renameTo(dst)) throw IllegalStateException("Rename failed")
            }
            Unit
        }
    }

    suspend fun deleteEntry(
        rootUriOrPath: String,
        isSaf: Boolean,
        relativePath: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isSaf) {
                val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                    ?: throw IllegalStateException("SAF folder unavailable")
                val node = resolveSafNode(rootDoc, relativePath)
                    ?: throw IllegalStateException("Target not found")
                if (!node.delete()) throw IllegalStateException("SAF delete failed")
            } else {
                val file = resolveLocalSafe(File(rootUriOrPath), relativePath)
                    ?: throw SecurityException("Invalid path")
                if (!file.deleteRecursively()) throw IllegalStateException("Delete failed")
            }
            Unit
        }
    }

    suspend fun copyOrMoveEntry(
        rootUriOrPath: String,
        isSaf: Boolean,
        sourceRel: String,
        destRel: String,
        deleteSource: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isSaf) {
            return@withContext copyOrMoveLocal(rootUriOrPath, sourceRel, destRel, deleteSource)
        }
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
                ?: throw IllegalStateException("SAF folder unavailable")
            val src = resolveSafNode(rootDoc, sourceRel) ?: throw IllegalStateException("Source not found: $sourceRel")
            if (src.isDirectory) {
                copySafDirRecursive(src, rootDoc, destRel)
            } else {
                val dstFile = ensureSafFile(rootDoc, destRel) ?: throw IllegalStateException("Cannot create destination: $destRel")
                context.contentResolver.openInputStream(src.uri)?.use { input ->
                    context.contentResolver.openOutputStream(dstFile.uri, "wt")?.use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Stream copy failed")
            }
            if (deleteSource && !src.delete()) {
                throw IllegalStateException("Copied, but failed to delete SAF source")
            }
            Unit
        }
    }

    private fun copySafDirRecursive(srcDir: DocumentFile, rootDoc: DocumentFile, destRel: String) {
        ensureSafDir(rootDoc, destRel)
        for (child in srcDir.listFiles()) {
            val name = child.name ?: continue
            val childDest = "$destRel/$name"
            if (child.isDirectory) {
                copySafDirRecursive(child, rootDoc, childDest)
            } else {
                val dstFile = ensureSafFile(rootDoc, childDest) ?: continue
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    context.contentResolver.openOutputStream(dstFile.uri, "wt")?.use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    suspend fun copyOrMoveLocal(
        rootPath: String,
        sourceRel: String,
        destRel: String,
        deleteSource: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val root = File(rootPath)
            val src = resolveLocalSafe(root, sourceRel) ?: throw SecurityException("Invalid source")
            val dst = resolveLocalSafe(root, destRel) ?: throw SecurityException("Invalid destination")
            dst.parentFile?.mkdirs()
            src.copyRecursively(dst, overwrite = true)
            if (deleteSource) src.deleteRecursively()
            Unit
        }
    }

    suspend fun searchFiles(
        rootUriOrPath: String,
        isSaf: Boolean,
        query: String,
        maxResults: Int = 80
    ): List<WorkspaceEntry> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val q = query.lowercase()
        val results = mutableListOf<WorkspaceEntry>()
        if (isSaf) {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath)) ?: return@withContext emptyList()
            fun walkSaf(doc: DocumentFile, prefix: String) {
                if (results.size >= maxResults) return
                for (child in doc.listFiles()) {
                    val name = child.name ?: continue
                    val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (name.lowercase().contains(q)) {
                        results.add(
                            WorkspaceEntry(
                                id = child.uri.toString(),
                                name = name,
                                relativePath = rel,
                                isDirectory = child.isDirectory,
                                sizeBytes = child.length(),
                                lastModified = child.lastModified(),
                                isSaf = true
                            )
                        )
                    }
                    if (child.isDirectory && results.size < maxResults) walkSaf(child, rel)
                }
            }
            walkSaf(rootDoc, "")
        } else {
            val root = File(rootUriOrPath)
            if (!root.exists()) return@withContext emptyList()
            root.walkTopDown()
                .onEnter { it.name != ".git" && it.name != "node_modules" && it.name != "build" }
                .filter { it != root && it.name.lowercase().contains(q) }
                .take(maxResults)
                .forEach { file ->
                    results.add(
                        WorkspaceEntry(
                            id = file.absolutePath,
                            name = file.name,
                            relativePath = file.relativeTo(root).path.replace(File.separatorChar, '/'),
                            isDirectory = file.isDirectory,
                            sizeBytes = if (file.isFile) file.length() else 0L,
                            lastModified = file.lastModified(),
                            isSaf = false
                        )
                    )
                }
        }
        results
    }

    suspend fun analyzeProject(rootUriOrPath: String, isSaf: Boolean): ProjectAnalysisSummary = withContext(Dispatchers.IO) {
        var files = 0
        var dirs = 0
        var size = 0L
        var todos = 0
        var hasGit = false
        var hasIgnore = false
        val langs = mutableMapOf<String, Int>()
        val large = mutableListOf<Pair<String, Long>>()
        val manifests = mutableListOf<String>()

        fun classifyExt(name: String) {
            if (name in setOf("package.json", "requirements.txt", "pyproject.toml", "Cargo.toml", "build.gradle.kts", "pom.xml")) {
                manifests.add(name)
            }
            if (name == ".gitignore") hasIgnore = true
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext.isNotBlank()) langs[ext] = (langs[ext] ?: 0) + 1
        }

        if (!isSaf) {
            val root = File(rootUriOrPath)
            hasGit = File(root, ".git").exists()
            root.walkTopDown()
                .onEnter { it.name != ".git" && it.name != "node_modules" && it.name != ".gradle" }
                .forEach { f ->
                    if (f == root) return@forEach
                    if (f.isDirectory) {
                        dirs++
                    } else {
                        files++
                        val len = f.length()
                        size += len
                        classifyExt(f.name)
                        if (len > 256 * 1024) large.add(f.relativeTo(root).path to len)
                        if (len < 128 * 1024 && isTextLike(f.name)) {
                            runCatching {
                                todos += f.readText().split("TODO", "FIXME").size - 1
                            }
                        }
                    }
                }
        } else {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootUriOrPath))
            fun walk(doc: DocumentFile, relPrefix: String) {
                for (c in doc.listFiles()) {
                    val name = c.name ?: continue
                    if (name == ".git") {
                        hasGit = true
                        continue
                    }
                    if (name == "node_modules") continue
                    val rel = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                    if (c.isDirectory) {
                        dirs++
                        walk(c, rel)
                    } else {
                        files++
                        val len = c.length()
                        size += len
                        classifyExt(name)
                        if (len > 256 * 1024) large.add(rel to len)
                    }
                }
            }
            if (rootDoc != null) walk(rootDoc, "")
        }

        ProjectAnalysisSummary(
            totalFiles = files,
            totalDirectories = dirs,
            totalSizeBytes = size,
            languageCounts = langs.toList().sortedByDescending { it.second }.take(8).toMap(),
            todoCount = todos.coerceAtLeast(0),
            largeFiles = large.take(10),
            hasGitRepo = hasGit,
            hasGitIgnore = hasIgnore,
            manifestsDetected = manifests.distinct()
        )
    }

    private fun isTextLike(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("kt", "java", "py", "js", "ts", "tsx", "html", "css", "json", "xml", "yaml", "yml", "md", "txt", "sh", "c", "cpp", "h")
    }

    fun resolveLocalSafe(rootDir: File, relativePath: String): File? {
        if (relativePath.isBlank()) return rootDir
        val clean = relativePath.trimStart('/')
        val candidate = File(rootDir, clean)
        val rootCanon = rootDir.canonicalPath
        val candCanon = candidate.canonicalPath
        return if (candCanon == rootCanon || candCanon.startsWith(rootCanon + File.separator)) {
            candidate
        } else null
    }

    private fun resolveSafDir(rootDoc: DocumentFile, subPath: String): DocumentFile? {
        if (subPath.isBlank()) return rootDoc
        var curr: DocumentFile = rootDoc
        for (segment in subPath.split('/').filter { it.isNotBlank() }) {
            curr = curr.findFile(segment)?.takeIf { it.isDirectory } ?: return null
        }
        return curr
    }

    private fun resolveSafNode(rootDoc: DocumentFile, relPath: String): DocumentFile? {
        var curr: DocumentFile = rootDoc
        for (segment in relPath.split('/').filter { it.isNotBlank() }) {
            curr = curr.findFile(segment) ?: return null
        }
        return curr
    }

    private fun ensureSafDir(rootDoc: DocumentFile, relPath: String): DocumentFile? {
        var curr: DocumentFile = rootDoc
        for (segment in relPath.split('/').filter { it.isNotBlank() }) {
            curr = curr.findFile(segment) ?: curr.createDirectory(segment) ?: return null
        }
        return curr
    }

    private fun ensureSafFile(rootDoc: DocumentFile, relPath: String): DocumentFile? {
        val parts = relPath.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val parent = if (parts.size == 1) rootDoc else ensureSafDir(rootDoc, parts.dropLast(1).joinToString("/")) ?: return null
        val name = parts.last()
        return parent.findFile(name) ?: parent.createFile("text/plain", name)
    }
}
