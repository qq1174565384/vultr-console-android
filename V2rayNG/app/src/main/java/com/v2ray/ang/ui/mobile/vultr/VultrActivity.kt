package com.v2ray.ang.ui.mobile.vultr

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity

class VultrActivity : BaseComponentActivity() {

    private val viewModel: VultrViewModel by viewModels()
    private var pendingAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        if (result.resultCode == Activity.RESULT_OK) {
            pendingAction?.invoke()
        }
        pendingAction = null
    }

    @Composable
    override fun ScreenContent() {
        val state by viewModel.state.collectAsStateWithLifecycle()
        val deploy by viewModel.deployState.collectAsStateWithLifecycle()
        var autoTriggered by rememberSaveable { mutableStateOf(false) }
        var exitAfterDestroy by rememberSaveable { mutableStateOf(false) }

        // 启动立即创建并连接：只在进入页面后触发一次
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
            withVpnPermission {
                if (guid != null) {
                    LauncherManager.startService(this@VultrActivity, guid)
                } else {
                    viewModel.createAndConnect()
                }
            }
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
            onBack = { finish() },
            onRefresh = viewModel::refresh,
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
            onDisconnect = viewModel::disconnect,
            onSelectInstance = viewModel::selectInstance,
            onToggleAutoStart = viewModel::setAutoStart,
            onToggleRemindExit = viewModel::setRemindExit,
            onCancelDeploy = viewModel::cancelDeploy,
            onDismissDeploy = viewModel::dismissDeploy,
            onImportLink = { link ->
                viewModel.importLink(link)?.let { guid ->
                    withVpnPermission { LauncherManager.startService(this, guid) }
                }
            },
            onConnect = { instanceId ->
                viewModel.guidFor(instanceId)?.let { guid ->
                    withVpnPermission { LauncherManager.startService(this, guid) }
                }
            }
        )
    }

    private fun withVpnPermission(action: () -> Unit) {
        if (!SettingsManager.isVpnMode()) {
            action()
            return
        }
        val intent = VpnService.prepare(this)
        if (intent == null) {
            action()
        } else {
            pendingAction = action
            vpnPermissionLauncher.launch(intent)
        }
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
