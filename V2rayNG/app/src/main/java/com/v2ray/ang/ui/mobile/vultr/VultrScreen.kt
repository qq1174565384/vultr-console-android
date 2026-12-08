package com.v2ray.ang.ui.mobile.vultr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.vultr.DeployRepository
import com.v2ray.ang.vultr.InstanceRegistry
import com.v2ray.ang.vultr.VultrInstance
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VultrScreen(
    state: VultrUiState,
    deploy: DeployRepository.State,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    onDestroyAllAndExit: () -> Unit,
    onOpenApiPage: () -> Unit,
    onDismissMessages: () -> Unit,
    onCreate: () -> Unit,
    onDisconnect: () -> Unit,
    onSelectInstance: (String) -> Unit,
    onToggleAutoStart: (Boolean) -> Unit,
    onToggleRemindExit: (Boolean) -> Unit,
    onCancelDeploy: () -> Unit,
    onDismissDeploy: () -> Unit,
    onImportLink: (String) -> Unit,
    onConnect: (String) -> Unit
) {
    var showKeyDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<VultrInstance?>(null) }

    BackHandler(enabled = state.remindExit && state.instances.isNotEmpty()) {
        showExitDialog = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Vultr控制台", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "按小时计费 · 销毁即停",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                navigationIcon = {
                    TextButton(onClick = {
                        if (state.remindExit && state.instances.isNotEmpty()) {
                            showExitDialog = true
                        } else {
                            onBack()
                        }
                    }) { Text("返回") }
                },
                actions = {
                    if (state.hasKey) {
                        TextButton(onClick = onRefresh, enabled = !state.loading) { Text("刷新") }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            state.error?.let {
                MessageBanner(text = it, isError = true, onDismiss = onDismissMessages)
            }
            state.message?.let {
                MessageBanner(text = it, isError = false, onDismiss = onDismissMessages)
            }
            if (!state.hasKey) {
                KeySetup(
                    loading = state.loading,
                    onSaveKey = onSaveKey,
                    onOpenApiPage = onOpenApiPage
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DeployCard(
                        deploy = deploy,
                        onCancel = onCancelDeploy,
                        onDismiss = onDismissDeploy
                    )
                    AccountCard(
                        state = state,
                        onChangeKey = { showKeyDialog = true },
                        onClearKey = { showClearDialog = true }
                    )
                    ConnectionCard(
                        state = state,
                        onCreate = onCreate,
                        onDisconnect = onDisconnect,
                        onSelectInstance = onSelectInstance,
                        onDeleteSelected = { pendingDelete = state.selectedInstance }
                    )
                    AutomationCard(
                        autoStart = state.autoStart,
                        remindExit = state.remindExit,
                        onAutoStart = { onToggleAutoStart(it) },
                        onRemindExit = { onToggleRemindExit(it) }
                    )
                    NodeConfigCard(
                        entry = state.selectedEntry,
                        onConnect = onConnect,
                        onImport = { showImportDialog = true }
                    )
                    InstanceSection(
                        state = state,
                        onDelete = { pendingDelete = it },
                        onConnect = onConnect,
                        onDeleteAll = { showDeleteAllDialog = true }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    if (showImportDialog) {
        ImportDialog(
            onDismiss = { showImportDialog = false },
            onImport = {
                showImportDialog = false
                onImportLink(it)
            }
        )
    }
    if (showKeyDialog) {
        KeyDialog(
            title = "更换 Vultr API Key",
            onDismiss = { showKeyDialog = false },
            onConfirm = {
                showKeyDialog = false
                onSaveKey(it)
            }
        )
    }
    if (showClearDialog) {
        ConfirmDialog(
            title = "清除 API Key？",
            text = "将删除本机保存的 Key、SSH 密钥与节点映射，不会销毁云端实例。",
            confirmText = "清除",
            onDismiss = { showClearDialog = false },
            onConfirm = {
                showClearDialog = false
                onClearKey()
            }
        )
    }
    if (showDeleteAllDialog) {
        ConfirmDialog(
            title = "销毁全部实例？",
            text = "将删除当前 API Key 下所有实例，计费随即停止，且无法恢复。",
            confirmText = "全部销毁",
            onDismiss = { showDeleteAllDialog = false },
            onConfirm = {
                showDeleteAllDialog = false
                onDeleteAll()
            }
        )
    }
    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("退出前销毁服务器？") },
            text = {
                Text(
                    "还有 ${state.instances.size} 台实例在计费。销毁后立即停止计费，且无法恢复。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExitDialog = false
                    onDestroyAllAndExit()
                }) {
                    Text("销毁并退出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showExitDialog = false
                        onBack()
                    }) { Text("保留并退出") }
                    TextButton(onClick = { showExitDialog = false }) { Text("取消") }
                }
            }
        )
    }
    pendingDelete?.let { instance ->
        val id = instance.id ?: return@let
        ConfirmDialog(
            title = "销毁实例？",
            text = "实例 ${instance.label ?: id.take(8)}（${instance.mainIp ?: "无 IP"}）将被永久删除，计费随即停止。",
            confirmText = "销毁",
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                onDelete(id)
            }
        )
    }
}

@Composable
private fun KeySetup(
    loading: Boolean,
    onSaveKey: (String) -> Unit,
    onOpenApiPage: () -> Unit
) {
    var key by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("填写 Vultr API Key", style = MaterialTheme.typography.titleLarge)
        Text(
            "打开 Vultr 控制台 → 右上角头像 → API → Enable API，复制 Personal Access Token。\n" +
                "每个人填自己的 Key；Key 只保存在本机加密存储中。",
            style = MaterialTheme.typography.bodyMedium
        )
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.trim() },
            label = { Text("Vultr API Key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { onSaveKey(key) },
            enabled = !loading && key.length >= 20,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (loading) "验证中…" else "验证并保存")
        }
        TextButton(onClick = onOpenApiPage, modifier = Modifier.fillMaxWidth()) {
            Text("打开 Vultr API 页面")
        }
    }
}

@Composable
private fun DeployCard(
    deploy: DeployRepository.State,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!deploy.running && deploy.error == null && !deploy.done) return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                when {
                    deploy.running -> "正在部署"
                    deploy.error != null -> "部署失败"
                    else -> "部署完成"
                },
                style = MaterialTheme.typography.titleMedium
            )
            if (deploy.running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (deploy.step.isNotBlank()) {
                Text(deploy.step, style = MaterialTheme.typography.bodyMedium)
            }
            if (deploy.detail.isNotBlank()) {
                Text(deploy.detail, style = MaterialTheme.typography.bodySmall)
            }
            deploy.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (deploy.running) {
                    OutlinedButton(onClick = onCancel) { Text("取消部署") }
                } else {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(
    state: VultrUiState,
    onChangeKey: () -> Unit,
    onClearKey: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("账户余额", style = MaterialTheme.typography.labelMedium)
                    Text(
                        "$" + String.format(Locale.US, "%.2f", state.account?.balance ?: 0.0),
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(state.account?.email ?: "-", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "实例 ${state.instances.size} 台",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onChangeKey) { Text("更换 Key") }
                TextButton(onClick = onClearKey) {
                    Text("清除 Key", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    state: VultrUiState,
    onCreate: () -> Unit,
    onDisconnect: () -> Unit,
    onSelectInstance: (String) -> Unit,
    onDeleteSelected: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = state.selectedInstance
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("连接控制", style = MaterialTheme.typography.titleMedium)
            Text("连接实例", style = MaterialTheme.typography.labelMedium)
            Box {
                OutlinedButton(
                    onClick = { expanded = true },
                    enabled = state.instances.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        selected?.let {
                            "${it.label ?: it.id?.take(8)} · ${it.mainIp ?: "IP 获取中"}"
                        } ?: "暂无实例，请先创建",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text("▾")
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    state.instances.forEach { instance ->
                        val id = instance.id ?: return@forEach
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "${instance.label ?: id.take(8)} · ${instance.mainIp ?: "IP 获取中"}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                expanded = false
                                onSelectInstance(id)
                            }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCreate, modifier = Modifier.weight(1f)) {
                    Text("创建并连接")
                }
                if (state.vpnRunning) {
                    OutlinedButton(onClick = onDisconnect, modifier = Modifier.weight(1f)) {
                        Text("断开")
                    }
                }
            }
            OutlinedButton(
                onClick = onDeleteSelected,
                enabled = selected != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("销毁服务器", color = MaterialTheme.colorScheme.error)
            }
            Text(
                "关机不停止计费，只有销毁才停止。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun AutomationCard(
    autoStart: Boolean,
    remindExit: Boolean,
    onAutoStart: (Boolean) -> Unit,
    onRemindExit: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("自动化", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                title = "启动立即创建并连接",
                desc = "打开 App 自动创建实例并连接",
                checked = autoStart,
                onCheckedChange = onAutoStart
            )
            SwitchRow(
                title = "退出提醒销毁服务器",
                desc = "返回键退出时提示销毁，避免继续计费",
                checked = remindExit,
                onCheckedChange = onRemindExit
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NodeConfigCard(
    entry: InstanceRegistry.Entry?,
    onConnect: (String) -> Unit,
    onImport: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("节点配置", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val current = entry
                    val link = current?.link
                    if (current != null && !link.isNullOrBlank()) {
                        Text("当前节点", style = MaterialTheme.typography.labelMedium)
                        Text(
                            link,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = {
                                copyText(context, link, "节点链接已复制")
                            }) { Text("复制链接") }
                            val guid = current.guid
                            if (!guid.isNullOrBlank()) {
                                TextButton(onClick = { onConnect(guid) }) { Text("连接") }
                            }
                        }
                    } else {
                        Text(
                            "当前实例没有本机节点，创建并连接后自动生成。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    TextButton(onClick = onImport) { Text("导入 vless 链接") }
                }
            }
        }
    }
}

@Composable
private fun InstanceSection(
    state: VultrUiState,
    onDelete: (VultrInstance) -> Unit,
    onConnect: (String) -> Unit,
    onDeleteAll: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("云端实例", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            if (state.instances.isNotEmpty()) {
                TextButton(onClick = onDeleteAll) {
                    Text("全部销毁", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (state.instances.isEmpty()) {
            Text(
                "还没有实例。点上面的「创建并连接」会自动创建实例、部署 Xray 并连接。",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            state.instances.forEach { instance ->
                InstanceCard(
                    instance = instance,
                    entry = instance.id?.let { state.mapped[it] },
                    busy = state.busyInstanceId != null && state.busyInstanceId == instance.id,
                    onDelete = { onDelete(instance) },
                    onConnect = { instance.id?.let(onConnect) }
                )
            }
        }
    }
}

@Composable
private fun InstanceCard(
    instance: VultrInstance,
    entry: InstanceRegistry.Entry?,
    busy: Boolean,
    onDelete: () -> Unit,
    onConnect: () -> Unit
) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    instance.label ?: instance.id?.take(8) ?: "实例",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    statusText(instance.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (instance.status == "active") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Text(
                "${instance.mainIp ?: "IP 获取中"} · ${instance.region ?: "-"} · ${instance.plan ?: "-"}",
                style = MaterialTheme.typography.bodySmall
            )
            if (entry != null) {
                Text(
                    "本机已有对应节点，可直接连接",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                entry?.link?.let { value ->
                    TextButton(onClick = {
                        copyText(context, value, "节点链接已复制")
                    }) { Text("复制链接") }
                }
                if (entry?.guid != null) {
                    TextButton(onClick = onConnect) { Text("连接") }
                }
                OutlinedButton(onClick = onDelete, enabled = !busy) {
                    Text(
                        if (busy) "销毁中…" else "销毁",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入 vless 链接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.trim() },
                    label = { Text("vless:// 链接") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = {
                    text = readClipboard(context).orEmpty()
                }) { Text("从剪贴板粘贴") }
                Text(
                    "用于连接 Windows 端创建的旧实例，或其它来源的节点。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onImport(text) },
                enabled = text.startsWith("vless://")
            ) { Text("导入并连接") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun MessageBanner(text: String, isError: Boolean, onDismiss: () -> Unit) {
    Surface(
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )
            TextButton(onClick = onDismiss) { Text("知道了") }
        }
    }
}

@Composable
private fun KeyDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.trim() },
                label = { Text("新的 API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = value.length >= 20
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun statusText(status: String?): String = when (status) {
    "active" -> "运行中"
    "pending" -> "创建中"
    "installing" -> "安装中"
    "stopped" -> "已关机"
    "suspended" -> "已暂停"
    else -> status ?: "未知"
}

private fun readClipboard(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    return manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
}

private fun copyText(context: Context, text: String, toast: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("vless", text))
    Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
}
