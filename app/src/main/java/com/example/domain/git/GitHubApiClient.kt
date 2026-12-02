package com.example.domain.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GitHubRepoSummary(
    val fullName: String,
    val cloneUrl: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val description: String
)

class GitHubApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun verifyTokenAndGetUser(token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("GitHub HTTP ${resp.code}")
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optString("login").ifBlank { throw IllegalStateException("Invalid GitHub response") }
            }
        }
    }

    suspend fun listUserRepos(token: String): Result<List<GitHubRepoSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/user/repos?sort=updated&per_page=30")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("GitHub HTTP ${resp.code}")
                val arr = JSONArray(resp.body?.string().orEmpty())
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        add(
                            GitHubRepoSummary(
                                fullName = obj.optString("full_name"),
                                cloneUrl = obj.optString("clone_url"),
                                isPrivate = obj.optBoolean("private"),
                                defaultBranch = obj.optString("default_branch", "main"),
                                description = obj.optString("description", "")
                            )
                        )
                    }
                }
            }
        }
    }
}
