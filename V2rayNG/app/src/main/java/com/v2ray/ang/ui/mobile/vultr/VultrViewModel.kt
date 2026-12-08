package com.v2ray.ang.ui.mobile.vultr

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.vultr.DeployRepository
import com.v2ray.ang.vultr.InstanceRegistry
import com.v2ray.ang.vultr.ProfileImporter
import com.v2ray.ang.vultr.SecurePrefs
import com.v2ray.ang.vultr.VultrAccount
import com.v2ray.ang.vultr.VultrApi
import com.v2ray.ang.vultr.VultrDeployService
import com.v2ray.ang.vultr.VultrInstance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VultrUiState(
    val hasKey: Boolean = false,
    val loading: Boolean = false,
    val account: VultrAccount? = null,
    val instances: List<VultrInstance> = emptyList(),
    val selectedInstanceId: String? = null,
    val mapped: Map<String, InstanceRegistry.Entry> = emptyMap(),
    val vpnRunning: Boolean = false,
    val autoStart: Boolean = false,
    val remindExit: Boolean = false,
    val busyInstanceId: String? = null,
    val error: String? = null,
    val message: String? = null
) {
    val selectedInstance: VultrInstance?
        get() = instances.firstOrNull { it.id == selectedInstanceId }
            ?: instances.firstOrNull()

    val selectedEntry: InstanceRegistry.Entry?
        get() = selectedInstance?.id?.let { mapped[it] }
}

class VultrViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(
        VultrUiState(
            hasKey = !SecurePrefs.getApiKey(application).isNullOrBlank(),
            autoStart = SecurePrefs.getBool(application, SecurePrefs.KEY_AUTO_START),
            remindExit = SecurePrefs.getBool(application, SecurePrefs.KEY_REMIND_EXIT)
        )
    )
    val state: StateFlow<VultrUiState> = _state.asStateFlow()
    val deployState: StateFlow<DeployRepository.State> = DeployRepository.state

    init {
        DeployRepository.restore(application)
        if (_state.value.hasKey) refresh()
    }

    fun saveKey(input: String) {
        val key = input.trim()
        if (key.length < 20) {
            _state.value = _state.value.copy(error = "API Key 长度不对，请从 Vultr 控制台重新复制")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, message = null)
            try {
                val account = withContext(Dispatchers.IO) { VultrApi.getAccount(key) }
                val oldKey = SecurePrefs.getApiKey(getApplication())
                if (oldKey != null && oldKey != key) cleanupAccountData()
                if (oldKey != key) {
                    SecurePrefs.putString(getApplication(), SecurePrefs.KEY_SSH_ID, null)
                    SecurePrefs.putString(getApplication(), SecurePrefs.KEY_SSH_NAME, null)
                    SecurePrefs.putSecret(getApplication(), SecurePrefs.KEY_SSH_PRIVATE, null)
                }
                SecurePrefs.setApiKey(getApplication(), key)
                if (SecurePrefs.getApiKey(getApplication()) != key) {
                    _state.value = _state.value.copy(loading = false, error = "保存 API Key 失败，请重试")
                    return@launch
                }
                _state.value = _state.value.copy(
                    loading = false,
                    hasKey = true,
                    account = account,
                    message = "已连接 Vultr 账户"
                )
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(loading = false, error = humanError(e))
            }
        }
    }

    fun refresh() {
        val key = SecurePrefs.getApiKey(getApplication())
        if (key.isNullOrBlank()) {
            _state.value = _state.value.copy(hasKey = false, loading = false)
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                val (account, instances) = withContext(Dispatchers.IO) {
                    VultrApi.getAccount(key) to VultrApi.getInstances(key)
                }
                val sorted = instances.sortedByDescending { it.dateCreated ?: "" }
                val mapped = InstanceRegistry.all(getApplication())
                val current = _state.value.selectedInstanceId
                val selected = current?.takeIf { id -> sorted.any { it.id == id } }
                    ?: sorted.firstOrNull { mapped.containsKey(it.id) }?.id
                    ?: sorted.firstOrNull()?.id
                _state.value = _state.value.copy(
                    loading = false,
                    hasKey = true,
                    account = account,
                    instances = sorted,
                    mapped = mapped,
                    selectedInstanceId = selected,
                    vpnRunning = CoreServiceManager.isRunning()
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(loading = false, error = humanError(e))
            }
        }
    }

    fun selectInstance(instanceId: String) {
        _state.value = _state.value.copy(selectedInstanceId = instanceId)
    }

    fun createAndConnect() {
        val context = getApplication<Application>()
        val region = SecurePrefs.getString(context, SecurePrefs.KEY_REGION) ?: "icn"
        try {
            val intent = Intent(context, VultrDeployService::class.java)
                .setAction(VultrDeployService.ACTION_START)
                .putExtra(VultrDeployService.EXTRA_REGION, region)
            ContextCompat.startForegroundService(context, intent)
            _state.value = _state.value.copy(message = "正在创建并连接，请保持网络畅通")
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = "启动部署失败：${e.message}")
        }
    }

    /** 自动启动时优先连接已存在的本机实例，没有则新建。 */
    fun autoConnectGuid(): String? {
        val context = getApplication<Application>()
        val mapped = InstanceRegistry.all(context)
        val preferred = _state.value.selectedInstanceId?.let { mapped[it] }
        return (preferred ?: mapped.values.firstOrNull())?.guid?.takeIf { it.isNotBlank() }
    }

    fun disconnect() {
        LauncherManager.stopService(getApplication())
        _state.value = _state.value.copy(vpnRunning = false, message = "已断开代理，实例仍在计费")
        viewModelScope.launch {
            delay(800)
            refresh()
        }
    }

    fun deleteInstance(instanceId: String) {
        val key = SecurePrefs.getApiKey(getApplication()) ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busyInstanceId = instanceId, error = null, message = null)
            try {
                withContext(Dispatchers.IO) {
                    try {
                        VultrApi.deleteInstance(key, instanceId)
                    } catch (e: VultrApi.VultrException) {
                        if (e.statusCode != 404) throw e
                    }
                }
                removeMappedProfile(instanceId)
                InstanceRegistry.remove(getApplication(), instanceId)
                _state.value = _state.value.copy(
                    busyInstanceId = null,
                    message = "已销毁，计费停止"
                )
                refresh()
            } catch (e: Exception) {
                _state.value = _state.value.copy(busyInstanceId = null, error = humanError(e))
            }
        }
    }

    fun deleteAllInstances() {
        val key = SecurePrefs.getApiKey(getApplication()) ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, message = null)
            val targets = _state.value.instances
            if (targets.isEmpty()) {
                _state.value = _state.value.copy(loading = false, message = "没有可销毁的实例")
                return@launch
            }
            var ok = 0
            val failed = mutableListOf<String>()
            for (item in targets) {
                val id = item.id ?: continue
                try {
                    withContext(Dispatchers.IO) {
                        try {
                            VultrApi.deleteInstance(key, id)
                        } catch (e: VultrApi.VultrException) {
                            if (e.statusCode != 404) throw e
                        }
                    }
                    removeMappedProfile(id)
                    InstanceRegistry.remove(getApplication(), id)
                    ok++
                } catch (e: Exception) {
                    failed.add("${item.label ?: id.take(8)}：${e.message?.take(40) ?: "失败"}")
                }
            }
            _state.value = _state.value.copy(
                loading = false,
                message = if (failed.isEmpty()) "已销毁 $ok 台实例" else "成功 $ok 台，失败 ${failed.size} 台",
                error = failed.takeIf { it.isNotEmpty() }?.joinToString("\n")
            )
            refresh()
        }
    }

    fun clearKey() {
        cleanupAccountData()
        SecurePrefs.clearAll(getApplication())
        _state.value = VultrUiState(hasKey = false)
    }

    fun setAutoStart(enabled: Boolean) {
        SecurePrefs.putBool(getApplication(), SecurePrefs.KEY_AUTO_START, enabled)
        _state.value = _state.value.copy(autoStart = enabled)
    }

    fun setRemindExit(enabled: Boolean) {
        SecurePrefs.putBool(getApplication(), SecurePrefs.KEY_REMIND_EXIT, enabled)
        _state.value = _state.value.copy(remindExit = enabled)
    }

    fun clearMessages() {
        _state.value = _state.value.copy(error = null, message = null)
    }

    fun cancelDeploy() {
        val context = getApplication<Application>()
        DeployRepository.requestCancel()
        runCatching {
            context.startService(
                Intent(context, VultrDeployService::class.java)
                    .setAction(VultrDeployService.ACTION_CANCEL)
            )
        }
    }

    fun dismissDeploy() {
        DeployRepository.dismiss(getApplication())
    }

    fun importLink(link: String): String? {
        val text = link.trim()
        if (text.isEmpty()) return null
        return try {
            val guid = ProfileImporter.import(getApplication(), text, "导入的节点")
            _state.value = _state.value.copy(message = "已导入节点，开始连接")
            guid
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = "导入失败：${e.message}")
            null
        }
    }

    fun guidFor(instanceId: String): String? = InstanceRegistry.guidOf(getApplication(), instanceId)

    private fun cleanupAccountData() {
        val registry = InstanceRegistry.all(getApplication())
        registry.values.forEach { entry ->
            removeProfile(entry.guid)
        }
        InstanceRegistry.clear(getApplication())
    }

    private fun removeMappedProfile(instanceId: String) {
        val entry = InstanceRegistry.all(getApplication())[instanceId]
        removeProfile(entry?.guid)
    }

    private fun removeProfile(guid: String?) {
        if (guid.isNullOrBlank()) return
        if (MmkvManager.getSelectServer() == guid) {
            LauncherManager.stopService(getApplication())
        }
        runCatching { MmkvManager.removeServer(guid) }
    }

    private fun humanError(e: Throwable): String = when (e) {
        is VultrApi.VultrException -> when (e.statusCode) {
            401 -> "API Key 无效或已过期，请重新填写"
            403 -> "该 API Key 没有权限执行此操作"
            404 -> "实例不存在或已被销毁"
            else -> "Vultr API 错误：${e.message}"
        }

        else -> "网络错误：${e.message ?: e.javaClass.simpleName}"
    }
}
