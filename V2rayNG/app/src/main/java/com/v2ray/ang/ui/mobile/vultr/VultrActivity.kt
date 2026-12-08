package com.v2ray.ang.ui.mobile.vultr

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.enums.PermissionType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.base.HelperBaseComponentActivity
import com.v2ray.ang.ui.mobile.main.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class VultrActivity : HelperBaseComponentActivity() {

    private val viewModel: VultrViewModel by viewModels()
    private var pendingAction: (() -> Unit)? = null
    private var permissionRequestInFlight = false
    private var pendingImportInstance: String? = null

    private val keyPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "读取私钥文件失败", Toast.LENGTH_SHORT).show()
            } else if (viewModel.importSshKey(text) == null) {
                val instanceId = pendingImportInstance
                if (instanceId != null) viewModel.connectExisting(instanceId)
            }
        }
        pendingImportInstance = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 与官方 MainActivity 保持一致：初始化 geo 资源
        SettingsManager.initAssets(this, assets)
        // 本 App 固定使用系统 VPN 模式，避免继承成“仅代理”导致不弹授权、也连不上
        MmkvManager.encodeSettings(AppConfig.PREF_MODE, AppConfig.VPN)
        viewModel.addLog("App 启动：已切换为 VPN 模式")
        viewModel.setVpnGranted(VpnService.prepare(this) == null)
        logEnvironment()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        permissionRequestInFlight = false
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.setVpnGranted(true)
            pendingAction?.invoke()
        } else {
            viewModel.setVpnGranted(false)
            Toast.makeText(this, "未授予 VPN 权限，无法建立连接", Toast.LENGTH_LONG).show()
        }
        pendingAction = null
    }

    @Composable
    override fun ScreenContent() {
        val state by viewModel.state.collectAsStateWithLifecycle()
        val deploy by viewModel.deployState.collectAsStateWithLifecycle()
        var autoTriggered by rememberSaveable { mutableStateOf(false) }
        var exitAfterDestroy by rememberSaveable { mutableStateOf(false) }

        // 进入页面主动申请 VPN 授权（已授权时不会弹窗；自动启动时交给自动启动流程）
        LaunchedEffect(state.autoStart) {
            if (!state.autoStart && VpnService.prepare(this@VultrActivity) != null) {
                viewModel.addLog("启动时未授权，主动请求 VPN 授权")
                withVpnPermission { }
            }
        }

        // 启动立即创建并连接：App 启动进入控制台后触发一次
        LaunchedEffect(
            state.hasKey,
            state.loading,
            state.autoStart,
            state.vpnRunning,
            deploy.running
        ) {
            if (autoTriggered || !state.hasKey || state.loading) return@LaunchedEffect
            if (deploy.running || state.vpnRunning) {
                autoTriggered = true
                return@LaunchedEffect
            }
            if (!state.autoStart) {
                autoTriggered = true
                return@LaunchedEffect
            }
            autoTriggered = true
            val guid = viewModel.autoConnectGuid()
            if (guid != null) {
                startTunnel(guid, state.vpnRunning)
            } else {
                withVpnPermission { viewModel.createAndConnect() }
            }
        }

        // 部署结束后刷新一次，更新 VPN 与实例状态
        LaunchedEffect(deploy.running, deploy.done) {
            if (!deploy.running && deploy.done) {
                delay(1500)
                viewModel.refresh()
                if (!deploy.connected) return@LaunchedEffect
                delay(5000)
                if (viewModel.state.value.vpnRunning) {
                    viewModel.refresh()
                } else if (deploy.guid != null) {
                    viewModel.addLog("部署完成但 VPN 未运行，前台重试")
                    startTunnel(deploy.guid!!, false)
                } else {
                    Toast.makeText(
                        this@VultrActivity,
                        "VPN 未启动：请在系统设置中允许本应用自启动、关联启动和后台活动后重试",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        // 读取已有实例节点成功后，自动启动 VPN
        LaunchedEffect(state.pendingConnectGuid) {
            val guid = state.pendingConnectGuid ?: return@LaunchedEffect
            startTunnel(guid, state.vpnRunning)
            viewModel.consumePendingConnect()
        }

        // 销毁并退出：等销毁完成且实例清空后关闭页面
        LaunchedEffect(exitAfterDestroy, state.loading, state.instances) {
            if (exitAfterDestroy && !state.loading && state.instances.isEmpty()) {
                finish()
            }
        }

        VultrScreen(
            state = state,
            deploy = deploy,
            onRefresh = viewModel::refresh,
            onExit = { finish() },
            onSaveKey = viewModel::saveKey,
            onClearKey = viewModel::clearKey,
            onDelete = viewModel::deleteInstance,
            onDeleteAll = viewModel::deleteAllInstances,
            onDestroyAllAndExit = {
                exitAfterDestroy = true
                viewModel.deleteAllInstances()
            },
            onOpenApiPage = { openApiPage() },
            onDismissMessages = viewModel::clearMessages,
            onCreate = { withVpnPermission { viewModel.createAndConnect() } },
            onCreateOnly = viewModel::createInstance,
            onDisconnect = viewModel::disconnect,
            onSelectInstance = viewModel::selectInstance,
            onSelectRegion = viewModel::selectRegion,
            onToggleAutoStart = viewModel::setAutoStart,
            onToggleRemindExit = viewModel::setRemindExit,
            onConnectExisting = { instanceId ->
                viewModel.connectExisting(instanceId)
            },
            onImportLink = { link ->
                viewModel.importLink(link)?.let { guid ->
                    startTunnel(guid, state.vpnRunning)
                }
            },
            onPickPrivateKey = { instanceId ->
                pendingImportInstance = instanceId
                keyPicker.launch(arrayOf("*/*"))
            },
            onClearImportedKey = viewModel::clearImportedKey,
            onRequestVpn = { withVpnPermission { } },
            onOpenStockUi = { openStockUi() },
            onCancelDeploy = viewModel::cancelDeploy,
            onDismissDeploy = viewModel::dismissDeploy
        )
    }

    /** 启动或切换节点：已连接且实例不同时先重启内核 */
    private fun startTunnel(guid: String, running: Boolean, allowRetry: Boolean = true) {
        val config = MmkvManager.decodeServerConfig(guid)
        if (config == null) {
            viewModel.addLog("节点配置不存在：$guid")
            Toast.makeText(this, "节点配置不存在，请重新导入链接", Toast.LENGTH_LONG).show()
            return
        }
        viewModel.addLog(
            "节点：${config.remarks} / ${config.configType} / ${config.server}:${config.serverPort}" +
                " / ${config.network} / ${config.security}" +
                (config.flow?.let { " / flow=$it" } ?: "") +
                " / 公钥=${if (config.publicKey.isNullOrBlank()) "无" else "有"}"
        )
        viewModel.addLog("启动节点：$guid（当前运行=$running）")
        // Android 17+ 本地网络权限；官方 MainActivity 在启动 VPN 前触发，未授权不影响提交
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            checkAndRequestPermission(PermissionType.ACCESS_LOCAL_NETWORK) {}
        }
        withVpnPermission {
            val ok = if (running && MmkvManager.getSelectServer() != guid) {
                MmkvManager.setSelectServer(guid)
                LauncherManager.restartServiceOrStart(this) {
                    LauncherManager.startService(this, guid)
                }
                true
            } else {
                LauncherManager.startService(this, guid)
            }
            viewModel.addLog(if (ok) "已提交 VPN 启动" else "VPN 启动请求失败")
            lifecycleScope.launch {
                delay(2500)
                viewModel.refresh()
                delay(4500)
                if (viewModel.state.value.vpnRunning) {
                    viewModel.refresh()
                } else if (allowRetry) {
                    viewModel.addLog("VPN 未运行，前台重试一次")
                    startTunnel(guid, false, allowRetry = false)
                } else {
                    viewModel.addLog("VPN 仍未启动，请检查荣耀应用启动管理/后台活动权限")
                    Toast.makeText(
                        this@VultrActivity,
                        "VPN 仍未启动：请在系统设置中允许本应用自启动、关联启动和后台活动后重试",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun withVpnPermission(action: () -> Unit) {
        if (permissionRequestInFlight) {
            viewModel.addLog("VPN 授权弹窗已打开，忽略重复请求")
            return
        }
        val intent = VpnService.prepare(this)
        viewModel.setVpnGranted(intent == null)
        if (intent == null) {
            action()
        } else {
            viewModel.addLog("打开系统 VPN 授权弹窗")
            permissionRequestInFlight = true
            pendingAction = action
            runCatching { vpnPermissionLauncher.launch(intent) }
                .onFailure {
                    permissionRequestInFlight = false
                    pendingAction = null
                    viewModel.addLog("无法打开授权页面：${it.message}")
                    Toast.makeText(
                        this,
                        "无法打开 VPN 授权页面：${it.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    /** 打开官方 v2rayNG 界面，用同一节点做对照测试 */
    private fun openStockUi() {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java))
        }.onFailure {
            viewModel.addLog("打开标准界面失败：${it.message}")
        }
        viewModel.addLog("已打开标准 v2rayNG 界面（对照测试）")
    }

    private fun logEnvironment() {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            "unknown"
        }
        viewModel.addLog(
            "环境：API ${Build.VERSION.SDK_INT} / 包 ${BuildConfig.APPLICATION_ID}" +
                " / 进程 $processName(pid ${android.os.Process.myPid()})" +
                " / 模式=${MmkvManager.decodeSettingsString(AppConfig.PREF_MODE)}"
        )
        val selected = MmkvManager.getSelectServer()
        val config = selected?.let { MmkvManager.decodeServerConfig(it) }
        viewModel.addLog(
            if (config == null) {
                "当前选中节点：无（$selected）"
            } else {
                "当前选中节点：${config.remarks} / ${config.configType} / ${config.server}:${config.serverPort}"
            }
        )
    }

    private fun openApiPage() {
        runCatching {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://my.vultr.com/settings/#settingsapi")
                )
            )
        }
    }
}
