package jp.pokoai.app

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import jp.pokoai.app.github.GithubActionsClient
import jp.pokoai.app.llm.ModelCatalog
import jp.pokoai.app.llm.ModelRepository
import jp.pokoai.app.llm.ModelSpec
import jp.pokoai.app.llm.ParsedText
import jp.pokoai.app.llm.ThinkingTextParser
import jp.pokoai.app.search.DuckDuckGoSearch
import jp.pokoai.app.search.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import org.json.JSONObject

enum class MessageRole { USER, ASSISTANT }

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val text: String,
    val thinking: String = "",
)

data class UiState(
    val models: List<ModelSpec> = ModelCatalog.models,
    val selectedModelId: String = ModelCatalog.models.first().id,
    val loadedModelId: String? = null,
    val downloadedModelIds: Set<String> = emptySet(),
    val backendGpu: Boolean = true,
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val isBusy: Boolean = false,
    val status: String = "モデルを選択してロードしてください",
    val error: String? = null,
    val downloadProgress: Map<String, Int> = emptyMap(),
    val hasImage: Boolean = false,
    val imageName: String? = null,
    val memoryWarning: String? = null,
    val githubRepository: String = "Python121212/PokoAI",
    val githubToken: String = "",
    val githubStatus: String? = null,
)

class PokoAIViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ModelRepository(application)
    private val githubClient = GithubActionsClient()
    private val duckDuckGoSearch = DuckDuckGoSearch()
    private val _uiState = MutableStateFlow(
        UiState(downloadedModelIds = ModelCatalog.models.filter { repository.isDownloaded(it) }.map { it.id }.toSet()),
    )
    val uiState = _uiState.asStateFlow()

    private val engine: InferenceEngine by lazy { AiChat.getInferenceEngine(application) }
    private var generationJob: Job? = null
    private var pendingImageFile: File? = null

    private val memoryCallback = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) handleMemoryPressure()
        }

        override fun onLowMemory() = handleMemoryPressure()

        override fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    init {
        getApplication<Application>().registerComponentCallbacks(memoryCallback)
    }

    override fun onCleared() {
        generationJob?.cancel()
        getApplication<Application>().unregisterComponentCallbacks(memoryCallback)
        super.onCleared()
    }

    val selectedModel: ModelSpec
        get() = ModelCatalog.find(_uiState.value.selectedModelId) ?: ModelCatalog.models.first()

    fun selectModel(id: String) {
        if (_uiState.value.isBusy || ModelCatalog.find(id) == null) return
        _uiState.update {
            it.copy(
                selectedModelId = id,
                error = null,
                status = if (it.loadedModelId == id) "ロード済みです" else "ロードボタンでモデルを読み込んでください",
            )
        }
    }

    fun setInput(value: String) {
        _uiState.update { it.copy(input = value, error = null) }
    }

    fun setBackend(useGpu: Boolean) {
        if (_uiState.value.isBusy) return
        if (_uiState.value.loadedModelId != null && _uiState.value.backendGpu != useGpu) {
            _uiState.update { it.copy(error = "バックエンドを変更するには一度アンロードしてください") }
            return
        }
        _uiState.update { it.copy(backendGpu = useGpu, error = null) }
    }

    fun setGithubRepository(value: String) {
        _uiState.update { it.copy(githubRepository = value, githubStatus = null, error = null) }
    }

    fun setGithubToken(value: String) {
        _uiState.update { it.copy(githubToken = value, githubStatus = null, error = null) }
    }

    fun attachImage(uri: Uri) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            try {
                val file = repository.importImage(uri)
                pendingImageFile?.delete()
                pendingImageFile = file
                _uiState.update {
                    it.copy(
                        hasImage = true,
                        imageName = uri.lastPathSegment ?: file.name,
                        error = null,
                        status = "画像を添付しました。送信時にVLへ自動委譲します",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "画像を読み込めません", status = "画像の添付に失敗") }
            }
        }
    }

    fun clearImage() = clearImage(deleteFile = true)

    fun downloadSelectedModel() {
        val model = selectedModel
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, error = null, status = "ダウンロード開始: ${model.name}") }
            try {
                repository.download(model) { fileName, progress ->
                    _uiState.update { state ->
                        state.copy(
                            status = "ダウンロード中: $fileName ($progress%)",
                            downloadProgress = state.downloadProgress + (fileName to progress),
                        )
                    }
                }
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        downloadedModelIds = state.downloadedModelIds + model.id,
                        status = "ダウンロード完了: ${model.name}",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "ダウンロードに失敗しました", status = "ダウンロード失敗") }
            }
        }
    }

    fun importSelectedModel(uri: Uri) {
        val model = selectedModel
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, error = null, status = "GGUFをインポート中...") }
            try {
                repository.importPrimaryFile(model, uri)
                val downloaded = repository.isDownloaded(model)
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        downloadedModelIds = if (downloaded) state.downloadedModelIds + model.id else state.downloadedModelIds,
                        status = if (downloaded) "インポート完了" else "本体をインポートしました。mmprojも必要です",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "インポートに失敗しました") }
            }
        }
    }

    fun deleteSelectedModel() {
        val model = selectedModel
        if (_uiState.value.isBusy) return
        if (_uiState.value.loadedModelId == model.id) {
            _uiState.update { it.copy(error = "削除前にモデルをアンロードしてください") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, status = "モデルファイルを削除中...") }
            try {
                repository.deleteModel(model)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        downloadedModelIds = it.downloadedModelIds - model.id,
                        status = "削除完了: ${model.name}",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "削除に失敗しました") }
            }
        }
    }

    fun loadSelectedModel() {
        if (_uiState.value.isBusy) return
        val model = selectedModel
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, error = null, status = "ネイティブエンジンを準備中...") }
            try {
                val usedGpu = loadModelInternal(model, _uiState.value.backendGpu)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        loadedModelId = model.id,
                        backendGpu = usedGpu,
                        status = if (usedGpu) "準備完了 (Vulkan)" else "準備完了 (CPUフォールバック)",
                        error = null,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isBusy = false, loadedModelId = null, error = e.message ?: "モデルのロードに失敗しました", status = "ロード失敗")
                }
            }
        }
    }

    fun unloadModel() {
        if (_uiState.value.isBusy || _uiState.value.loadedModelId == null) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, status = "アンロード中...") }
            try {
                unloadNative()
                _uiState.update { it.copy(isBusy = false, loadedModelId = null, status = "アンロード完了") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "アンロードに失敗しました") }
            }
        }
    }

    fun sendMessage() {
        val state = _uiState.value
        val text = state.input.trim()
        if (text.isEmpty() || state.isBusy) return
        if (state.loadedModelId == null) {
            _uiState.update { it.copy(error = "先にモデルをロードしてください") }
            return
        }

        val imageFile = pendingImageFile
        val userMessage = ChatMessage("user-${System.currentTimeMillis()}", MessageRole.USER, text)
        val assistantId = "assistant-${System.currentTimeMillis()}"
        val assistantMessage = ChatMessage(assistantId, MessageRole.ASSISTANT, "")
        _uiState.update {
            it.copy(
                input = "",
                messages = it.messages + userMessage + assistantMessage,
                isBusy = true,
                status = "生成中...",
                error = null,
            )
        }

        generationJob = viewModelScope.launch {
            try {
                generateResponse(text, imageFile, assistantId)
                try {
                    verifyResponse(text, assistantId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(error = "検証に失敗したため、直前の応答を保持しました: ${e.message}", status = "応答完了（検証失敗）")
                    }
                }
                clearImage(deleteFile = true)
                _uiState.update { it.copy(isBusy = false, status = "応答完了") }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isBusy = false, status = "生成を停止しました") }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { engine.cleanUp() } }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        loadedModelId = null,
                        error = e.message ?: "生成に失敗しました",
                        status = "生成失敗",
                    )
                }
            }
        }
    }

    fun searchWeb() {
        val state = _uiState.value
        if (state.isBusy) return
        if (state.loadedModelId == null) {
            _uiState.update { it.copy(error = "検索結果を要約するにはモデルをロードしてください") }
            return
        }
        if (state.hasImage) {
            _uiState.update { it.copy(error = "Web検索では画像を解除してください") }
            return
        }
        val request = state.input.trim()
        if (request.isBlank()) {
            _uiState.update { it.copy(error = "検索語を入力してください") }
            return
        }
        val userMessage = ChatMessage("user-${System.currentTimeMillis()}", MessageRole.USER, request)
        val assistantId = "assistant-${System.currentTimeMillis()}"
        _uiState.update {
            it.copy(
                input = "",
                messages = it.messages + userMessage + ChatMessage(assistantId, MessageRole.ASSISTANT, ""),
                isBusy = true,
                status = "DuckDuckGoで検索中...",
                error = null,
            )
        }
        generationJob = viewModelScope.launch {
            try {
                val results = duckDuckGoSearch.search(request)
                if (results.isEmpty()) throw IOException("検索結果がありません")
                _uiState.update { it.copy(status = "検索結果をローカルLLMが要約中...") }
                streamResponse(buildSearchPrompt(request, results), assistantId)
                try {
                    verifyResponse(request, assistantId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { current -> current.copy(error = "検証に失敗しました: ${e.message}") }
                }
                _uiState.update { it.copy(isBusy = false, status = "検索応答完了") }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isBusy = false, status = "検索を停止しました") }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runCatching { engine.cleanUp() } }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        loadedModelId = null,
                        error = e.message ?: "Web検索に失敗しました",
                        status = "検索失敗",
                    )
                }
            }
        }
    }

    private fun buildSearchPrompt(request: String, results: List<SearchResult>): String = buildString {
        appendLine("次のDuckDuckGo検索結果を参考に、依頼に答えてください。出典 URLを示し、確認できない事実は推測しないでください。")
        appendLine("依頼: $request")
        results.forEachIndexed { index, result ->
            appendLine("\n[${index + 1}] ${result.title}\nURL: ${result.url}\n${result.snippet}")
        }
    }

    /** Converts the current request into a REST operation with the loaded local model, then runs it in Actions. */
    fun runGithubOperation() {
        val state = _uiState.value
        if (state.isBusy) return
        if (state.loadedModelId == null) {
            _uiState.update { it.copy(error = "GitHub操作の設計にはモデルをロードしてください") }
            return
        }
        val request = state.input.trim().ifEmpty {
            state.messages.lastOrNull { it.role == MessageRole.USER }?.text.orEmpty()
        }
        if (request.isBlank()) {
            _uiState.update { it.copy(error = "GitHubへの依頼を入力してください") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, error = null, githubStatus = "ローカルLLMがGitHub操作を設計中...") }
            try {
                val rawOperation = generateText(
                    """
                        次の依頼をGitHub REST API操作に変換してください。JSONのみを返し、markdownは付けないでください。
                        形式: {"method":"GET|POST|PUT|PATCH|DELETE","path":"/repos/owner/repo/...","body":{...}}
                        pathは/repos/...または/issues,...などの相対パスでも可。bodyはJSONオブジェクトにしてください。
                        依頼: $request
                    """.trimIndent(),
                    predictLength = 384,
                )
                val operation = parseOperation(rawOperation)
                _uiState.update { it.copy(githubStatus = "Actionsへ操作を送信中: $operation") }
                val requestId = githubClient.dispatch(state.githubRepository, state.githubToken, operation)
                _uiState.update { it.copy(githubStatus = "Actionsを実行中... (request: $requestId)") }
                var result: String? = null
                for (attempt in 0 until 12) {
                    delay(5_000)
                    result = githubClient.readResult(state.githubRepository, state.githubToken, requestId)
                    if (result != null) break
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        githubStatus = result?.take(6_000)
                            ?: "Actionsの結果Issueがまだありません。Actions画面で実行状況を確認してください",
                        error = null,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        error = e.message ?: "GitHub Actions操作に失敗しました",
                        githubStatus = "GitHub操作を完了できませんでした",
                    )
                }
            }
        }
    }

    private fun parseOperation(raw: String): JSONObject {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) throw IOException("LLMがGitHub操作のJSONを返しませんでした")
        return JSONObject(raw.substring(start, end + 1))
    }

    fun stopGeneration() {
        generationJob?.cancel()
        if (_uiState.value.loadedModelId == null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { engine.cleanUp() } }
            _uiState.update { it.copy(isBusy = false, loadedModelId = null, status = "生成を停止しモデルをアンロードしました") }
        }
    }

    private suspend fun generateResponse(request: String, imageFile: File?, assistantId: String) {
        val state = _uiState.value
        val currentModel = ModelCatalog.find(state.loadedModelId) ?: return
        val visionModel = ModelCatalog.models.first { it.supportsVision }

        if (imageFile != null && currentModel.id != visionModel.id) {
            if (currentModel.id == ModelCatalog.models.first().id) {
                _uiState.update { it.copy(status = "Qwen3.5が画像委譲の計画を作成中...") }
                val plan = generateText(
                    "画像が添付されています。Qwen3-VLへ画像解析を委譲し、その結果を統合する簡潔な計画を立ててください。",
                    predictLength = 192,
                )
                appendThinking(assistantId, "委譲計画:\n${parseComplete(plan).answer.ifBlank { plan }}")
            }

            _uiState.update { it.copy(status = "前のモデルをアンロードし、VLへ切り替え中...") }
            unloadNative()
            _uiState.update { it.copy(loadedModelId = null) }

            val visionGpu = loadModelInternal(visionModel, state.backendGpu)
            _uiState.update {
                it.copy(
                    loadedModelId = visionModel.id,
                    backendGpu = visionGpu,
                    status = "Qwen3-VLが画像を解析中...",
                )
            }
            val visionRaw = generateText(request, predictLength = 512, imagePath = imageFile.absolutePath)
            val visionAnswer = parseComplete(visionRaw).let { parsed ->
                parsed.answer.ifBlank { visionRaw }
            }
            appendThinking(assistantId, "画像解析（VL）:\n$visionAnswer")

            _uiState.update { it.copy(status = "VLをアンロードし、元のモデルを再起動中...") }
            unloadNative()
            _uiState.update { it.copy(loadedModelId = null) }

            val primaryGpu = loadModelInternal(currentModel, state.backendGpu)
            _uiState.update {
                it.copy(
                    loadedModelId = currentModel.id,
                    backendGpu = primaryGpu,
                    status = "元のモデルで画像解析結果を統合中...",
                )
            }
            streamResponse(buildIntegrationPrompt(request, visionAnswer), assistantId)
        } else {
            streamResponse(request, assistantId, imageFile?.absolutePath)
        }
    }

    private suspend fun loadModelInternal(model: ModelSpec, requestedGpu: Boolean): Boolean {
        val modelFile = repository.fileFor(model.primaryFile)
        if (!modelFile.isFile) throw IOException("GGUFがありません。先にダウンロードまたはインポートしてください")
        val mmprojPath = model.mmprojFile?.let { modelFile ->
            val file = repository.fileFor(modelFile)
            if (!file.isFile) throw IOException("mmprojがありません。先にダウンロードしてください: ${modelFile.fileName}")
            file.absolutePath
        }
        checkMemory(model)

        val llama = engine
        val nativeState = awaitNativeReady(llama)
        when (nativeState) {
            is InferenceEngine.State.Error -> {
                try {
                    withContext(Dispatchers.IO) { llama.cleanUp() }
                } catch (_: Exception) {
                    throw nativeState.exception
                }
            }
            is InferenceEngine.State.ModelReady -> withContext(Dispatchers.IO) { llama.cleanUp() }
            is InferenceEngine.State.Initialized -> Unit
            else -> throw IOException("ネイティブエンジンがビジーです: $nativeState")
        }

        var usedGpu = requestedGpu
        try {
            llama.loadModel(
                pathToModel = modelFile.absolutePath,
                gpuLayers = if (requestedGpu) 99 else 0,
                contextSize = model.contextSize,
                mmprojPath = mmprojPath,
            )
        } catch (gpuError: Exception) {
            if (!requestedGpu) throw gpuError
            _uiState.update { it.copy(status = "Vulkanロードに失敗したためCPUで再試行します") }
            try {
                withContext(Dispatchers.IO) { llama.cleanUp() }
            } catch (_: Exception) {
                // The next load will report any remaining native state error.
            }
            llama.loadModel(
                pathToModel = modelFile.absolutePath,
                gpuLayers = 0,
                contextSize = model.contextSize,
                mmprojPath = mmprojPath,
            )
            usedGpu = false
        }

        llama.setSystemPrompt(model.systemPrompt)
        return usedGpu
    }

    private suspend fun unloadNative() {
        withContext(Dispatchers.IO) { engine.cleanUp() }
    }

    private suspend fun streamResponse(prompt: String, assistantId: String, imagePath: String? = null) {
        val parser = ThinkingTextParser()
        engine.sendUserPrompt(prompt, predictLength = 512, imagePath = imagePath).collect { token ->
            val parsed = parser.push(token)
            appendParsed(assistantId, parsed)
        }
        appendParsed(assistantId, parser.finish())
    }

    private suspend fun generateText(prompt: String, predictLength: Int = 512, imagePath: String? = null): String {
        val output = StringBuilder()
        engine.sendUserPrompt(prompt, predictLength = predictLength, imagePath = imagePath).collect { token ->
            output.append(token)
        }
        return output.toString()
    }

    private suspend fun verifyResponse(originalRequest: String, assistantId: String) {
        repeat(2) { index ->
            val current = _uiState.value.messages.first { it.id == assistantId }
            _uiState.update { it.copy(status = "自己反省・検証 ${index + 1}/2 を実行中...") }
            val prompt = """
                次の応答を自己反省・検証してください。事実確認、依頼への適合性、矛盾を点検し、必要な修正だけを反映した最終応答を返してください。
                元の依頼:
                $originalRequest

                現在の応答:
                ${current.text}

                <think>検証点と修正点を簡潔に記述</think>
                修正済みの最終応答:
            """.trimIndent()
            val raw = generateText(prompt, predictLength = 384)
            val parsed = parseComplete(raw)
            val revised = parsed.answer.ifBlank { if (raw.isBlank()) current.text else raw }
            _uiState.update { state ->
                state.copy(
                    messages = state.messages.map { message ->
                        if (message.id == assistantId) {
                            message.copy(
                                thinking = (message.thinking + "\n\n検証 ${index + 1}:\n" + parsed.thinking).trim(),
                                text = revised,
                            )
                        } else message
                    },
                )
            }
        }
    }

    private fun buildIntegrationPrompt(request: String, visionAnswer: String): String = """
        元の依頼: $request
        Qwen3-VLによる画像解析結果: $visionAnswer
        上記の画像解析結果を踏まえて、元の依頼に答える最終応答を日本語で作成してください。
    """.trimIndent()

    private fun parseComplete(raw: String): ParsedText {
        val parser = ThinkingTextParser()
        val first = parser.push(raw)
        val last = parser.finish()
        return ParsedText(first.thinking + last.thinking, first.answer + last.answer)
    }

    private fun appendParsed(assistantId: String, parsed: ParsedText) {
        if (parsed.thinking.isEmpty() && parsed.answer.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { message ->
                    if (message.id == assistantId) {
                        message.copy(
                            thinking = message.thinking + parsed.thinking,
                            text = message.text + parsed.answer,
                        )
                    } else message
                },
            )
        }
    }

    private fun appendThinking(assistantId: String, text: String) {
        if (text.isBlank()) return
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { message ->
                    if (message.id == assistantId) {
                        message.copy(thinking = (message.thinking + "\n\n" + text).trim())
                    } else message
                },
            )
        }
    }

    private suspend fun awaitNativeReady(llama: InferenceEngine): InferenceEngine.State {
        return withTimeoutOrNull(20_000) {
            llama.state.first { current ->
                current is InferenceEngine.State.Initialized ||
                    current is InferenceEngine.State.ModelReady ||
                    current is InferenceEngine.State.Error
            }
        } ?: throw IOException("ネイティブエンジンの初期化がタイムアウトしました")
    }

    private fun checkMemory(model: ModelSpec) {
        val activityManager = getApplication<Application>().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val headroom = if (model.sizeGiB >= 4.0) 2_000_000_000L else 1_500_000_000L
        val required = model.totalBytes + headroom
        if (memoryInfo.availMem >= required) {
            _uiState.update { it.copy(memoryWarning = null) }
            return
        }
        val warning = "空きRAMが少ないため、モデル使用後にメモリ圧迫時自動アンロードを行います（必要約${required / 1_000_000_000L}GB、利用可能約${memoryInfo.availMem / 1_000_000_000L}GB）"
        val lowMemoryDevice = activityManager.getMemoryClass() < 192 ||
            (memoryInfo.totalMem > 0L && memoryInfo.totalMem < 6_000_000_000L)
        if (lowMemoryDevice) throw IOException("$warning。端末のメモリが不足しています")
        _uiState.update { it.copy(memoryWarning = warning) }
    }

    private fun handleMemoryPressure() {
        val state = _uiState.value
        if (state.loadedModelId == null && !state.isBusy) return
        generationJob?.cancel()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { runCatching { engine.cleanUp() } }
            } catch (_: Exception) {
                // The memory warning remains visible even if native cleanup is already incomplete.
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    loadedModelId = null,
                    status = "メモリ圧迫のためモデルをアンロードしました",
                    error = "LMK/メモリ圧迫への対策としてモデルを解放しました。必要時は再ロードしてください",
                )
            }
        }
    }

    private fun clearImage(deleteFile: Boolean) {
        if (deleteFile) pendingImageFile?.delete()
        pendingImageFile = null
        _uiState.update { it.copy(hasImage = false, imageName = null) }
    }
}
