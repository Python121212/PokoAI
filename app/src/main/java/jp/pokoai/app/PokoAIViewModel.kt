package jp.pokoai.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import jp.pokoai.app.llm.ModelCatalog
import jp.pokoai.app.llm.ModelRepository
import jp.pokoai.app.llm.ModelSpec
import jp.pokoai.app.llm.ThinkingTextParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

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
)

class PokoAIViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ModelRepository(application)
    private val _uiState = MutableStateFlow(
        UiState(downloadedModelIds = ModelCatalog.models.filter { repository.isDownloaded(it) }.map { it.id }.toSet()),
    )
    val uiState = _uiState.asStateFlow()

    private val engine: InferenceEngine by lazy { AiChat.getInferenceEngine(application) }
    private var generationJob: Job? = null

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
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        downloadedModelIds = if (repository.isDownloaded(model)) state.downloadedModelIds + model.id else state.downloadedModelIds,
                        status = if (repository.isDownloaded(model)) "インポート完了" else "本体をインポートしました。mmprojも必要です",
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "インポートに失敗しました") }
            }
        }
    }

    fun loadSelectedModel() {
        if (_uiState.value.isBusy) return
        val model = selectedModel
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, error = null, status = "ネイティブエンジンを準備中...") }
            try {
                val modelFile = repository.fileFor(model.primaryFile)
                if (!modelFile.isFile) throw IOException("GGUFがありません。先にダウンロードまたはインポートしてください")
                checkMemory(model)
                val llama = engine
                awaitNativeReady(llama)

                if (_uiState.value.loadedModelId != null) {
                    _uiState.update { it.copy(status = "前のモデルをアンロード中...") }
                    withContext(Dispatchers.IO) { llama.cleanUp() }
                }

                val requestedGpu = _uiState.value.backendGpu
                var usedGpu = requestedGpu
                try {
                    llama.loadModel(
                        pathToModel = modelFile.absolutePath,
                        gpuLayers = if (requestedGpu) 99 else 0,
                        contextSize = model.contextSize,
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
                    )
                    usedGpu = false
                }

                llama.setSystemPrompt(model.systemPrompt)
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
                withContext(Dispatchers.IO) { engine.cleanUp() }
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
            val parser = ThinkingTextParser()
            try {
                engine.sendUserPrompt(text, predictLength = 512).collect { token ->
                    val parsed = parser.push(token)
                    if (parsed.thinking.isNotEmpty() || parsed.answer.isNotEmpty()) {
                        _uiState.update { current ->
                            current.copy(
                                messages = current.messages.map { message ->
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
                }
                _uiState.update { it.copy(isBusy = false, status = "応答完了") }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isBusy = false, status = "生成を停止しました") }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false, error = e.message ?: "生成に失敗しました", status = "生成失敗") }
            }
        }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        if (_uiState.value.loadedModelId == null) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { engine.cleanUp() } }
            _uiState.update { it.copy(isBusy = false, loadedModelId = null, status = "生成を停止しモデルをアンロードしました") }
        }
    }

    private suspend fun awaitNativeReady(llama: InferenceEngine) {
        val state = withTimeoutOrNull(20_000) {
            llama.state.first { current ->
                current is InferenceEngine.State.Initialized ||
                    current is InferenceEngine.State.ModelReady ||
                    current is InferenceEngine.State.Error
            }
        } ?: throw IOException("ネイティブエンジンの初期化がタイムアウトしました")
        if (state is InferenceEngine.State.Error) throw state.exception
    }

    private fun checkMemory(model: ModelSpec) {
        val activityManager = getApplication<Application>().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val headroom = if (model.sizeGiB >= 4.0) 2_000_000_000L else 1_500_000_000L
        val required = model.totalBytes + headroom
        if (memoryInfo.availMem < required) {
            throw IOException("空きRAMが不足しています（必要約${required / 1_000_000_000L}GB、利用可能約${memoryInfo.availMem / 1_000_000_000L}GB）")
        }
    }
}
