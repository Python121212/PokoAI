package jp.pokoai.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.pokoai.app.ChatMessage
import jp.pokoai.app.MessageRole
import jp.pokoai.app.PokoAIViewModel
import jp.pokoai.app.UiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PokoAIScreen(viewModel: PokoAIViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedModel = state.models.first { it.id == state.selectedModelId }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importSelectedModel)
    }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::attachImage)
    }
    var showGithub by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PokoAI") },
                colors = TopAppBarDefaults.topAppBarColors(),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.models, key = { it.id }) { model ->
                    FilterChip(
                        selected = model.id == state.selectedModelId,
                        onClick = { viewModel.selectModel(model.id) },
                        label = { Text(model.name) },
                    )
                }
            }

            Text(
                text = "${selectedModel.name} · ${selectedModel.quantization} · %.1f GB".format(selectedModel.sizeGb),
                style = MaterialTheme.typography.titleSmall,
            )
            selectedModel.warning?.let { warning ->
                Text(text = warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = {
                        if (state.loadedModelId == selectedModel.id) viewModel.unloadModel()
                        else viewModel.loadSelectedModel()
                    },
                    enabled = !state.isBusy && state.downloadedModelIds.contains(selectedModel.id),
                ) {
                    Text(if (state.loadedModelId == selectedModel.id) "アンロード" else "ロード")
                }
                OutlinedButton(
                    onClick = viewModel::downloadSelectedModel,
                    enabled = !state.isBusy && !state.downloadedModelIds.contains(selectedModel.id),
                ) { Text("ダウンロード") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = !state.isBusy,
                ) { Text("GGUF選択") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { imageLauncher.launch(arrayOf("image/*")) },
                    enabled = !state.isBusy,
                ) { Text(if (state.hasImage) "画像変更" else "画像添付") }
                if (state.hasImage) {
                    OutlinedButton(onClick = viewModel::clearImage, enabled = !state.isBusy) {
                        Text("画像解除")
                    }
                    Text(
                        text = state.imageName.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                OutlinedButton(onClick = viewModel::deleteSelectedModel, enabled = !state.isBusy) {
                    Text("削除")
                }
            }

            OutlinedButton(
                onClick = { showGithub = !showGithub },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (showGithub) "GitHub設定を閉じる" else "GitHub Actions設定") }

            if (showGithub) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = state.githubRepository,
                        onValueChange = viewModel::setGithubRepository,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("GitHub repository (owner/name)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = state.githubToken,
                        onValueChange = viewModel::setGithubToken,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("GitHub token (Actions write)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    OutlinedButton(
                        onClick = viewModel::runGithubOperation,
                        enabled = !state.isBusy && state.githubToken.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("LLM操作をActionsで実行") }
                    state.githubStatus?.let { githubStatus ->
                        Text(githubStatus, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.backendGpu) "Vulkan GPU" else "CPU")
                Switch(checked = state.backendGpu, onCheckedChange = viewModel::setBackend)
            }

            Text(
                text = state.status,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
            )
            state.memoryWarning?.let { warning ->
                Text(text = warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            state.error?.let { error ->
                Text(text = error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.messages, key = { it.id }) { message ->
                    MessageBubble(message)
                }
            }

            OutlinedTextField(
                value = state.input,
                onValueChange = viewModel::setInput,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("メッセージを入力") },
                minLines = 2,
                maxLines = 5,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = viewModel::sendMessage,
                    enabled = !state.isBusy && state.input.isNotBlank() && state.loadedModelId != null,
                ) { Text("送信") }
                OutlinedButton(
                    onClick = viewModel::searchWeb,
                    enabled = !state.isBusy && state.input.isNotBlank() && state.loadedModelId != null && !state.hasImage,
                ) { Text("Web検索") }
                if (state.isBusy) {
                    OutlinedButton(onClick = viewModel::stopGeneration) { Text("停止") }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(0.92f),
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (message.thinking.isNotBlank()) {
                    Text("思考プロセス", style = MaterialTheme.typography.labelSmall)
                    Text(message.thinking, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    text = message.text.ifBlank { if (message.role == MessageRole.ASSISTANT) "…" else message.text },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
