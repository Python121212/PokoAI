package jp.pokoai.app.llm

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

class ModelRepository(context: Context) {
    private val appContext = context.applicationContext
    private val client = OkHttpClient.Builder().followRedirects(true).build()

    val modelsDirectory: File = File(
        appContext.getExternalFilesDir("models") ?: File(appContext.filesDir, "models"),
        "gguf",
    ).apply { mkdirs() }

    fun fileFor(file: ModelFile): File = File(modelsDirectory, file.fileName)

    fun isDownloaded(model: ModelSpec): Boolean = model.files.all { modelFile ->
        val file = fileFor(modelFile)
        file.isFile && file.length() > 0L && isValidGguf(file)
    }

    suspend fun download(model: ModelSpec, onProgress: (String, Int) -> Unit) = withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        model.files.forEach { modelFile ->
            val target = fileFor(modelFile)
            if (target.isFile && target.length() == modelFile.sizeBytes && isValidGguf(target)) {
                onProgress(modelFile.fileName, 100)
                return@forEach
            }

            val partial = File(target.parentFile, "${target.name}.part")
            if (partial.exists() && !partial.delete()) {
                throw IOException("Could not remove incomplete download: ${partial.name}")
            }
            val request = Request.Builder().url(modelFile.url).build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Download failed (${response.code}): ${modelFile.fileName}")
                    }
                    val body = response.body ?: throw IOException("Empty response body: ${modelFile.fileName}")
                    val expectedBytes = if (body.contentLength() > 0L) body.contentLength() else modelFile.sizeBytes
                    var copied = 0L
                    partial.outputStream().use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                output.write(buffer, 0, count)
                                copied += count
                                val percent = if (expectedBytes > 0L) {
                                    ((copied.toDouble() / expectedBytes) * 100.0).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                onProgress(modelFile.fileName, percent)
                            }
                        }
                    }
                    if (expectedBytes > 0L && copied != expectedBytes) {
                        throw IOException("Size mismatch for ${modelFile.fileName}: expected $expectedBytes, got $copied")
                    }
                    if (!isValidGguf(partial)) {
                        throw IOException("Downloaded file is not a valid GGUF: ${modelFile.fileName}")
                    }
                    if (target.exists() && !target.delete()) {
                        throw IOException("Could not replace ${target.name}")
                    }
                    if (!partial.renameTo(target)) {
                        throw IOException("Could not finalize ${target.name}")
                    }
                    onProgress(modelFile.fileName, 100)
                }
            } catch (e: Exception) {
                if (partial.exists()) partial.delete()
                throw e
            }
        }
    }

    suspend fun importPrimaryFile(model: ModelSpec, uri: Uri) = withContext(Dispatchers.IO) {
        importFile(model.primaryFile, uri)
    }

    suspend fun importFile(modelFile: ModelFile, uri: Uri) = withContext(Dispatchers.IO) {
        val target = fileFor(modelFile)
        val partial = File(target.parentFile, "${target.name}.part")
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                partial.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("Could not open the selected GGUF")
            if (!isValidGguf(partial)) throw IOException("Selected file is not a valid GGUF")
            if (target.exists() && !target.delete()) throw IOException("Could not replace ${target.name}")
            if (!partial.renameTo(target)) throw IOException("Could not finalize ${target.name}")
        } catch (e: Exception) {
            if (partial.exists()) partial.delete()
            throw e
        }
    }

    suspend fun deleteModel(model: ModelSpec) = withContext(Dispatchers.IO) {
        model.files.forEach { modelFile ->
            val target = fileFor(modelFile)
            if (target.exists() && !target.delete()) throw IOException("Could not delete ${target.name}")
            File(modelsDirectory, "${target.name}.part").delete()
        }
    }

    /** Copies an image into private cache so native code can decode it from a stable path. */
    suspend fun importImage(uri: Uri): File = withContext(Dispatchers.IO) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected image")
        val output = File.createTempFile("pokoai-image-", ".img", appContext.cacheDir)
        try {
            input.use { source -> output.outputStream().use { destination -> source.copyTo(destination) } }
            if (output.length() == 0L) throw IOException("Selected image is empty")
            output
        } catch (e: Exception) {
            output.delete()
            throw e
        }
    }

    private fun isValidGguf(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return file.inputStream().use { input ->
            val magic = ByteArray(4)
            var offset = 0
            while (offset < magic.size) {
                val count = input.read(magic, offset, magic.size - offset)
                if (count < 0) return false
                offset += count
            }
            magic.contentEquals(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
        }
    }
}
