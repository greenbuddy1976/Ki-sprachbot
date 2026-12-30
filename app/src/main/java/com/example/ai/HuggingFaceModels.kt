package com.example.ai

import com.example.voice.ModelFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** One downloadable .litertlm file of a Hugging Face repository. */
data class HubModel(
    val repoId: String,
    val displayName: String,
    val description: String,
    val file: ModelFile,
    val recommendedRamGb: Int
) {
    val id: String get() = "hf:$repoId/${file.name}"

    /** Unique per repository, because many repositories call their file "model.litertlm". */
    val localFileName: String
        get() = "${repoId}_${file.name}".replace(Regex("[^a-zA-Z0-9._-]"), "_")

    val isUncensored: Boolean
        get() = Regex("ablit|uncens|heretic|unfilter|dolphin", RegexOption.IGNORE_CASE)
            .containsMatchIn("$repoId/${file.name}")
}

data class HubSearchState(
    val isLoading: Boolean = false,
    /** null as long as nothing was searched. */
    val results: List<HubModel>? = null,
    val error: String? = null
)

class HuggingFaceModels(private val client: OkHttpClient = OkHttpClient()) {

    /** Finds public models in the format this app can run; an empty [query] lists the most popular. */
    suspend fun search(query: String): List<HubModel> = searchAll(listOf(query))

    suspend fun searchUncensored(): List<HubModel> =
        searchAll(listOf("abliterated", "uncensored", "heretic"))

    private suspend fun searchAll(queries: List<String>): List<HubModel> = withContext(Dispatchers.IO) {
        coroutineScope {
            val repos = queries.map { async { searchRepos(it) } }.awaitAll().flatten()
                .distinctBy { it.first }
                .sortedByDescending { it.second }
                .take(MAX_REPOS)
            repos.map { (id, _) -> async { runCatching { loadRepo(id) }.getOrDefault(emptyList()) } }
                .awaitAll()
                .flatten()
                .distinctBy { it.file.sha256 } // Copies of the same file are common.
        }
    }

    private fun searchRepos(query: String): List<Pair<String, Int>> {
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("search", query.trim())
            .addQueryParameter("filter", "litert-lm")
            .addQueryParameter("sort", "downloads")
            .addQueryParameter("limit", MAX_REPOS.toString())
            .build()
        val array = JSONArray(get(url.toString()))
        return (0 until array.length()).map {
            val repo = array.getJSONObject(it)
            repo.getString("id") to repo.optInt("downloads")
        }
    }

    private fun loadRepo(id: String): List<HubModel> = parseRepo(JSONObject(get("$API/$id?blobs=true")))

    private fun get(url: String): String =
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            response.body?.string() ?: throw IOException("Empty response")
        }

    companion object {
        private const val API = "https://huggingface.co/api/models"
        private const val MAX_REPOS = 30
        private const val MAX_BYTES = 6_500_000_000L

        // Builds for browsers, Macs or the AI chip of one processor, and speech models without chat.
        private val unsupported =
            Regex("web|tensor|_g5|-g5|qualcomm|qnn|sm8\\d|mediatek|mt6\\d|npu|intel|[-_]mac[-_]|[-_](asr|tts)[-_]", RegexOption.IGNORE_CASE)

        /** The original models by Google with their normal limits, open to everybody. */
        val standard: List<HubModel> = listOf(
            hubModel(
                repoId = "litert-community/gemma-4-E2B-it-litert-lm",
                revision = "c6a1202a829ddd234650c1adaebfa7215c935c8b",
                fileName = "gemma-4-E2B-it.litertlm",
                sizeBytes = 2_481_831_936L,
                sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
                displayName = "Gemma 4 klein",
                description = "Schneller. Hilft bei fast allem, lehnt heikle Themen meistens ab."
            ),
            hubModel(
                repoId = "litert-community/gemma-4-E4B-it-litert-lm",
                revision = "b36a48015f01c40eb6f973fc4dd3b7e67d1f734e",
                fileName = "gemma-4-E4B-it.litertlm",
                sizeBytes = 3_486_040_064L,
                sha256 = "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d",
                displayName = "Gemma 4 groß",
                description = "Klüger, antwortet langsamer. Nur für starke Handys."
            )
        )

        fun isStandard(localFileName: String): Boolean = standard.any { it.localFileName == localFileName }

        /** Both were tested with LiteRT-LM: they load, speak German and swear when asked to. */
        val recommended: List<HubModel> = listOf(
            hubModel(
                repoId = "csabag76/gemma-4-E2B-it-abliterated-litert-lm",
                revision = "6e6d6e68ab2ff9873e01d69d6c3421658fb4c840",
                fileName = "gemma-4-E2B-it-abliterated.litertlm",
                sizeBytes = 2_588_147_712L,
                sha256 = "0ebc29dcd1533a46a84b0078656ffa7010eaa07282fd2b0b6586556373409fd9",
                displayName = "Gemma 4 klein (abliterated)",
                description = "Empfohlen. Schneller, lehnt nur noch selten etwas ab."
            ),
            hubModel(
                repoId = "olekk/gemma-4-E4B-it-abliterated-litert-lm",
                revision = "a4eecccd3b0ba1777660180cda60a396eedcb8aa",
                fileName = "gemma-4-E4B-it-abliterated.litertlm",
                sizeBytes = 3_659_530_240L,
                sha256 = "f5a6625e0368e853743c91b39fa6ac6a8add1fc4825b18f98f518966610f2a88",
                displayName = "Gemma 4 groß (abliterated)",
                description = "Größeres Modell, antwortet langsamer."
            )
        )

        fun parseRepo(repo: JSONObject): List<HubModel> {
            // Gated repositories need a Hugging Face login, which this app does not have.
            if (repo.optString("gated", "false") != "false" || repo.optBoolean("private")) return emptyList()
            val id = repo.getString("id")
            val files = repo.optJSONArray("siblings") ?: return emptyList()
            return (0 until files.length()).mapNotNull { index ->
                val file = files.getJSONObject(index)
                val path = file.getString("rfilename")
                val sha256 = file.optJSONObject("lfs")?.optString("sha256").orEmpty()
                val size = file.optLong("size")
                if (!path.endsWith(".litertlm") || sha256.isEmpty() || size !in 1..MAX_BYTES) return@mapNotNull null
                if (unsupported.containsMatchIn("$id/$path")) return@mapNotNull null
                val name = path.substringAfterLast('/').removeSuffix(".litertlm")
                hubModel(
                    repoId = id,
                    revision = repo.getString("sha"),
                    fileName = path,
                    sizeBytes = size,
                    sha256 = sha256,
                    displayName = (if (name == "model") id.substringAfter('/') else name).replace(Regex("[-_]+"), " "),
                    description = "Von ${id.substringBefore('/')} · Nicht von StimmKI getestet"
                )
            }
        }

        private fun hubModel(
            repoId: String,
            revision: String,
            fileName: String,
            sizeBytes: Long,
            sha256: String,
            displayName: String,
            description: String
        ) = HubModel(
            repoId = repoId,
            displayName = displayName,
            description = description,
            file = ModelFile(
                name = fileName.substringAfterLast('/'),
                url = "https://huggingface.co/$repoId/resolve/$revision/$fileName",
                sizeBytes = sizeBytes,
                sha256 = sha256
            ),
            recommendedRamGb = if (sizeBytes < 3_000_000_000L) 6 else 12
        )
    }
}
