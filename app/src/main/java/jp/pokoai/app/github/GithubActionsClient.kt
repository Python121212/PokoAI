package jp.pokoai.app.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Dispatches LLM-generated REST operations to the repository's Actions workflow. */
class GithubActionsClient {
    private val client = OkHttpClient.Builder().followRedirects(false).build()

    suspend fun dispatch(repository: String, token: String, operation: JSONObject): String = withContext(Dispatchers.IO) {
        validateRepository(repository)
        require(token.isNotBlank()) { "GitHubトークンを入力してください" }
        validateOperation(operation)
        val requestId = UUID.randomUUID().toString()
        val payload = JSONObject()
            .put("requestId", requestId)
            .put("operation", operation)
        post(
            repository = repository,
            token = token,
            path = "/dispatches",
            body = JSONObject().put("event_type", "pokoai.llm").put("client_payload", payload).toString(),
        )
        requestId
    }

    /** Reads the result issue created by the Actions workflow. The operation itself runs in Actions. */
    suspend fun readResult(repository: String, token: String, requestId: String): String? = withContext(Dispatchers.IO) {
        validateRepository(repository)
        require(token.isNotBlank()) { "GitHubトークンを入力してください" }
        val response = get(
            repository = repository,
            token = token,
            path = "/issues?state=all&per_page=100",
        )
        val issues = JSONArray(response)
        val title = "PokoAI result $requestId"
        for (index in 0 until issues.length()) {
            val issue = issues.getJSONObject(index)
            if (issue.optString("title") == title) return@withContext issue.optString("body")
        }
        null
    }

    private fun validateRepository(repository: String) {
        require(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(repository)) {
            "リポジトリは owner/name 形式で入力してください"
        }
    }

    private fun validateOperation(operation: JSONObject) {
        val method = operation.optString("method", "GET").uppercase()
        require(method in setOf("GET", "POST", "PUT", "PATCH", "DELETE")) {
            "サポートしないHTTPメソッドです: $method"
        }
        val path = operation.optString("path")
        require(path.startsWith("/") && !path.startsWith("//")) {
            "GitHub APIのパスを / から始めて指定してください"
        }
    }

    private fun post(repository: String, token: String, path: String, body: String): String {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$repository$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub Actionsの起動に失敗 (${response.code}): ${response.body?.string().orEmpty()}")
            }
            response.body?.string().orEmpty()
        }
    }

    private fun get(repository: String, token: String, path: String): String {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$repository$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub結果の取得に失敗 (${response.code}): ${response.body?.string().orEmpty()}")
            }
            response.body?.string().orEmpty()
        }
    }
}
