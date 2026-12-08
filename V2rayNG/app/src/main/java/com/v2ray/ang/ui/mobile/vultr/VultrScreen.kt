package com.v2ray.ang.ui.mobile.vultr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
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
    onRefresh: () -> Unit,
    onExit: () -> Unit,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    onDestroyAllAndExit: () -> Unit,
    onOpenApiPage: () -> Unit,
    onDismissMessages: () -> Unit,
    onCreate: () -> Unit,
    onCreateOnly: () -> Unit,
    onDisconnect: () -> Unit,
    onSelectInstance: (String) -> Unit,
    onSelectRegion: (String) -> Unit,
    onToggleAutoStart: (Boolean) -> Unit,
    onToggleRemindExit: (Boolean) -> Unit,
    onConnectExisting: (String) -> Unit,
    onImportLink: (String) -> Unit,
    onPickPrivateKey: (String?) -> Unit,
    onClearImportedKey: () -> Unit,
    onRequestVpn: () -> Unit,
    onOpenStockUi: () -> Unit,
    onCancelDeploy: () -> Unit,
    onDismissDeploy: () -> Unit
) {
    var showKeyDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<VultrInstance?>(null) }
    val selectedId = state.selectedInstance?.id
    val canConnectSelected = selectedId != null &&
        (state.mapped[selectedId] != null || state.importedKey ||
            state.portable.contains(selectedId))

    BackHandler(enabled = state.remindExit && state.instances.isNotEmpty()) {
        showExitDialog = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(10.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "V",
                                color = Color.White,
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text("Vultr控制台", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "按小时计费 · 销毁即停",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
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
                    BalanceCard(
                        state = state,
                        onChangeKey = { showKeyDialog = true },
                        onClearKey = { showClearDialog = true }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ServerStatCard(
                            state = state,
                            modifier = Modifier.weight(1f)
                        )
                        ProxyStatCard(
                            state = state,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    ConnectionCard(
                        state = state,
                        canConnect = canConnectSelected,
                        onCreate = onCreate,
                        onCreateOnly = onCreateOnly,
                        onConnectSelected = {
                            selectedId?.let(onConnectExisting)
                        },
                        onDisconnect = onDisconnect,
                        onSelectInstance = onSelectInstance,
                        onSelectRegion = onSelectRegion,
                        onDeleteSelected = { pendingDelete = state.selectedInstance }
                    )
                    AutomationCard(
                        autoStart = state.autoStart,
                        remindExit = state.remindExit,
                        onAutoStart = onToggleAutoStart,
                        onRemindExit = onToggleRemindExit
                    )
                    NodeConfigCard(
                        state = state,
                        onImport = { showImportDialog = true },
                        onPickPrivateKey = { onPickPrivateKey(null) },
                        onClearImportedKey = onClearImportedKey
                    )
                    InstanceSection(
                        state = state,
                        onDelete = { pendingDelete = it },
                        onConnect = onConnectExisting,
                        onDeleteAll = { showDeleteAllDialog = true }
                    )
                    DiagnosticCard(
                        state = state,
                        onRequestVpn = onRequestVpn,
                        onOpenStockUi = onOpenStockUi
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
                        onExit()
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
private fun BalanceCard(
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
                    Text("可用额度", style = MaterialTheme.typography.labelMedium)
                    Text(
                        money(state.available),
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (state.available < 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "充值 ${money(state.credit)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "未结 ${money(state.pending)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                state.account?.email ?: "-",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
private fun ServerStatCard(
    state: VultrUiState,
    modifier: Modifier = Modifier
) {
    val instance = state.selectedInstance
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("当前服务器", style = MaterialTheme.typography.labelMedium)
            Text(
                statusText(instance?.status),
                style = MaterialTheme.typography.titleMedium,
                color = if (instance?.status == "active") {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                instance?.mainIp ?: "—",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                regionName(state, instance?.region),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ProxyStatCard(
    state: VultrUiState,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("代理状态", style = MaterialTheme.typography.labelMedium)
            Text(
                if (state.vpnRunning) "运行中" else "已关闭",
                style = MaterialTheme.typography.titleMedium,
                color = if (state.vpnRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                "系统 VPN",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                if (state.vpnRunning) "流量已接管" else "点“只开代理”启动",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    state: VultrUiState,
    canConnect: Boolean,
    onCreate: () -> Unit,
    onCreateOnly: () -> Unit,
    onConnectSelected: () -> Unit,
    onDisconnect: () -> Unit,
    onSelectInstance: (String) -> Unit,
    onSelectRegion: (String) -> Unit,
    onDeleteSelected: () -> Unit
) {
    var instanceExpanded by remember { mutableStateOf(false) }
    var regionExpanded by remember { mutableStateOf(false) }
    val selected = state.selectedInstance
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("连接控制", style = MaterialTheme.typography.titleMedium)
            Text("创建实例、开关本地代理或销毁服务器", style = MaterialTheme.typography.bodySmall)

            Text("机房", style = MaterialTheme.typography.labelMedium)
            Box {
                OutlinedButton(
                    onClick = { regionExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        regionName(state, state.region),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text("▾")
                }
                DropdownMenu(
                    expanded = regionExpanded,
                    onDismissRequest = { regionExpanded = false }
                ) {
                    if (state.regionsLoading) {
                        DropdownMenuItem(
                            text = { Text("加载中…") },
                            onClick = {}
                        )
                    }
                    state.regions.forEach { region ->
                        val id = region.id ?: return@forEach
                        DropdownMenuItem(
                            text = {
                                Text(
                                    regionName(state, id),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                regionExpanded = false
                                onSelectRegion(id)
                            }
                        )
                    }
                }
            }

            Text("连接实例", style = MaterialTheme.typography.labelMedium)
            Box {
                OutlinedButton(
                    onClick = { instanceExpanded = true },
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
                    expanded = instanceExpanded,
                    onDismissRequest = { instanceExpanded = false }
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
                                instanceExpanded = false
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
                OutlinedButton(onClick = onCreateOnly, modifier = Modifier.weight(1f)) {
                    Text("新建实例")
                }
            }
            Text(
                "新建实例只创建并部署，不自动连接。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onConnectSelected,
                    enabled = selected != null && canConnect &&
                        state.connectingInstanceId == null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.connectingInstanceId != null) "读取中…" else "只开代理"
                    )
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    enabled = state.vpnRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("只关代理")
                }
            }
            if (selected != null && !canConnect) {
                Text(
                    "该实例没有本机节点配置，无法连接。可新建实例，或先在「节点配置」导入对应的 SSH 私钥。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
            Text("忘记关闭时自动止损", style = MaterialTheme.typography.bodySmall)
            SwitchRow(
                title = "启动立即创建并连接",
                desc = "打开 App 自动创建实例并连接",
                checked = autoStart,
                onCheckedChange = onAutoStart
            )
            SwitchRow(
                title = "退出提醒销毁服务器",
                desc = "退出时提示销毁，避免继续计费",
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
    state: VultrUiState,
    onImport: () -> Unit,
    onPickPrivateKey: () -> Unit,
    onClearImportedKey: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val entry = state.selectedEntry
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
                        }
                    } else {
                        Text(
                            "当前实例没有本机节点，创建并连接后自动生成。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onPickPrivateKey) {
                            Text(if (state.importedKey) "重新导入私钥" else "导入 Windows 私钥")
                        }
                        if (state.importedKey) {
                            TextButton(onClick = onClearImportedKey) {
                                Text("删除私钥", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    if (state.importedKey) {
                        Text(
                            "已导入 Windows 私钥，可直接连接已有实例。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    TextButton(onClick = onImport) { Text("粘贴 vless 链接") }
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
            Column {
                Text("云端实例", style = MaterialTheme.typography.titleMedium)
                Text(
                    "共 ${state.instances.size} 台 · 销毁后立即停止计费",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.instances.isNotEmpty()) {
                TextButton(onClick = onDeleteAll) {
                    Text("全部销毁", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (state.instances.isEmpty()) {
            Text(
                "还没有实例。点「创建并连接」会自动创建、部署并连接；点「新建实例」只创建不连接。",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            state.instances.forEach { instance ->
                val entry = instance.id?.let { state.mapped[it] }
                val portable = instance.id != null && state.portable.contains(instance.id)
                InstanceCard(
                    state = state,
                    instance = instance,
                    entry = entry,
                    portable = portable,
                    readable = entry != null || portable || state.importedKey,
                    busy = state.busyInstanceId != null && state.busyInstanceId == instance.id,
                    connecting = state.connectingInstanceId != null &&
                        state.connectingInstanceId == instance.id,
                    onDelete = { onDelete(instance) },
                    onConnect = { instance.id?.let(onConnect) }
                )
            }
        }
    }
}

@Composable
private fun InstanceCard(
    state: VultrUiState,
    instance: VultrInstance,
    entry: InstanceRegistry.Entry?,
    portable: Boolean,
    readable: Boolean,
    busy: Boolean,
    connecting: Boolean,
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
                "${instance.mainIp ?: "IP 获取中"} · ${regionName(state, instance.region)} · ${instance.plan ?: "-"}",
                style = MaterialTheme.typography.bodySmall
            )
            if (entry != null) {
                Text(
                    "本机已有对应节点，可直接连接",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (portable) {
                Text(
                    "节点已写入实例标签，任何设备可直接连接（跨设备）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (readable) {
                Text(
                    "已导入 SSH 私钥，可读取该实例的节点配置",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    "该实例由其它端创建，本机没有对应私钥，不提供连接",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                if (readable) {
                    TextButton(
                        onClick = onConnect,
                        enabled = instance.status == "active" && !connecting &&
                            state.connectingInstanceId == null
                    ) {
                        Text(if (connecting) "读取中…" else "连接")
                    }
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
        title = { Text("粘贴 vless 链接") },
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

private fun money(value: Double): String = "$" + String.format(Locale.US, "%.2f", value)

@Composable
private fun DiagnosticCard(
    state: VultrUiState,
    onRequestVpn: () -> Unit,
    onOpenStockUi: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("诊断日志", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "展开")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (state.vpnGranted) {
                        true -> "VPN 授权：已授权"
                        false -> "VPN 授权：未授权"
                        null -> "VPN 授权：未知"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRequestVpn) { Text("请求授权") }
            }
            TextButton(onClick = onOpenStockUi) { Text("打开标准 v2rayNG 界面（对照测试）") }
            if (expanded) {
                Text(
                    state.logs.ifEmpty { listOf("暂无日志") }.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall
                )
                if (state.logs.isNotEmpty()) {
                    TextButton(onClick = {
                        copyText(context, state.logs.joinToString("\n"), "诊断日志已复制")
                    }) { Text("复制日志") }
                }
            }
        }
    }
}

private val CITY_CN = mapOf(
    "Johannesburg" to "约翰内斯堡", "Tel Aviv" to "特拉维夫", "Bangalore" to "班加罗尔",
    "Delhi NCR" to "德里", "Mumbai" to "孟买", "Osaka" to "大阪", "Tokyo" to "东京",
    "Seoul" to "首尔", "Singapore" to "新加坡", "Melbourne" to "墨尔本", "Sydney" to "悉尼",
    "Frankfurt" to "法兰克福", "Madrid" to "马德里", "Paris" to "巴黎", "London" to "伦敦",
    "Manchester" to "曼彻斯特", "Amsterdam" to "阿姆斯特丹", "Warsaw" to "华沙",
    "Stockholm" to "斯德哥尔摩", "Toronto" to "多伦多", "Mexico City" to "墨西哥城",
    "Atlanta" to "亚特兰大", "Chicago" to "芝加哥", "Dallas" to "达拉斯",
    "Los Angeles" to "洛杉矶", "Miami" to "迈阿密", "New Jersey" to "新泽西",
    "Seattle" to "西雅图", "Silicon Valley" to "硅谷", "São Paulo" to "圣保罗",
    "Santiago" to "圣地亚哥"
)

private val COUNTRY_CN = mapOf(
    "ZA" to "南非", "IL" to "以色列", "IN" to "印度", "JP" to "日本", "KR" to "韩国",
    "SG" to "新加坡", "AU" to "澳大利亚", "DE" to "德国", "ES" to "西班牙", "FR" to "法国",
    "GB" to "英国", "NL" to "荷兰", "PL" to "波兰", "SE" to "瑞典", "CA" to "加拿大",
    "MX" to "墨西哥", "US" to "美国", "BR" to "巴西", "CL" to "智利"
)

private fun regionName(state: VultrUiState, regionId: String?): String {
    if (regionId.isNullOrBlank()) return "—"
    val region = state.regions.firstOrNull { it.id == regionId }
    val city = region?.city?.takeIf { it.isNotBlank() }?.let { CITY_CN[it] ?: it }
    val country = region?.country?.takeIf { it.isNotBlank() }?.let { COUNTRY_CN[it] ?: it }
    val text = listOfNotNull(city, country).joinToString(" / ")
    return if (text.isBlank()) regionId else "$text ($regionId)"
}

private fun statusText(status: String?): String = when (status) {
    "active" -> "运行中"
    "pending" -> "创建中"
    "installing" -> "安装中"
    "stopped" -> "已关机"
    "suspended" -> "已暂停"
    else -> status ?: "—"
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
