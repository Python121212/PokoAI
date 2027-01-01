package jp.pokoai.app.llm

data class ModelFile(
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
)

data class ModelSpec(
    val id: String,
    val name: String,
    val quantization: String,
    val sizeGiB: Double,
    val contextSize: Int,
    val files: List<ModelFile>,
    val systemPrompt: String,
    val supportsVision: Boolean = false,
    val warning: String? = null,
) {
    val primaryFile: ModelFile get() = files.first()
    val mmprojFile: ModelFile? get() = files.firstOrNull { it.fileName.startsWith("mmproj-") }
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    val sizeGb: Double get() = totalBytes / 1_000_000_000.0
    val sizeGiB: Double get() = totalBytes / (1024.0 * 1024.0 * 1024.0)
}

object ModelCatalog {
    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "qwen35-4b-q5-k-m",
            name = "Qwen3.5 4B",
            quantization = "Q5_K_M",
            contextSize = 2048,
            files = listOf(
                ModelFile(
                    fileName = "Qwen_Qwen3.5-4B-Q5_K_M.gguf",
                    url = "https://huggingface.co/bartowski/Qwen_Qwen3.5-4B-GGUF/resolve/main/Qwen_Qwen3.5-4B-Q5_K_M.gguf",
                    sizeBytes = 3_443_763_168L,
                ),
            ),
            systemPrompt = "あなたはPokoAIの親切なアシスタントです。日本語で簡潔かつ正確に答えてください。",
        ),
        ModelSpec(
            id = "qwen3-vl-4b-q4-k-m",
            name = "Qwen3-VL 4B",
            quantization = "Q4_K_M",
            contextSize = 2048,
            files = listOf(
                ModelFile(
                    fileName = "Qwen3VL-4B-Instruct-Q4_K_M.gguf",
                    url = "https://huggingface.co/Qwen/Qwen3-VL-4B-Instruct-GGUF/resolve/main/Qwen3VL-4B-Instruct-Q4_K_M.gguf",
                    sizeBytes = 2_497_281_664L,
                ),
                ModelFile(
                    fileName = "mmproj-Qwen3VL-4B-Instruct-F16.gguf",
                    url = "https://huggingface.co/Qwen/Qwen3-VL-4B-Instruct-GGUF/resolve/main/mmproj-Qwen3VL-4B-Instruct-F16.gguf",
                    sizeBytes = 836_180_256L,
                ),
            ),
            systemPrompt = "あなたは画像とテキストを扱うアシスタントです。画像を確認する必要がある場合はその旨を明示してください。",
            supportsVision = true,
        ),
        ModelSpec(
            id = "qwen25-coder-7b-q4-k-m",
            name = "Qwen2.5-Coder 7B",
            quantization = "Q4_K_M",
            contextSize = 2048,
            files = listOf(
                ModelFile(
                    fileName = "Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf",
                    url = "https://huggingface.co/bartowski/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf",
                    sizeBytes = 4_683_074_336L,
                ),
            ),
            systemPrompt = "あなたはコーディングに特化したアシスタントです。コードと実行手順を正確に示してください。",
            warning = "8GB RAMではLMKリスクがあります。単独利用を推奨します。",
        ),
    )

    fun find(id: String): ModelSpec? = models.firstOrNull { it.id == id }
}
