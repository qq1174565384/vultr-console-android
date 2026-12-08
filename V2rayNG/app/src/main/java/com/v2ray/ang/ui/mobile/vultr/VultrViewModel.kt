package com.v2ray.ang.ui.mobile.vultr

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.Utils
import com.v2ray.ang.vultr.DeployRepository
import com.v2ray.ang.vultr.InstanceRegistry
import com.v2ray.ang.vultr.PortableProfile
import com.v2ray.ang.vultr.ProfileImporter
import com.v2ray.ang.vultr.SecurePrefs
import com.v2ray.ang.vultr.SshDeployer
import com.v2ray.ang.vultr.SshKeyManager
import com.v2ray.ang.vultr.VultrAccount
import com.v2ray.ang.vultr.VultrApi
import com.v2ray.ang.vultr.VultrDeployService
import com.v2ray.ang.vultr.VultrInstance
import com.v2ray.ang.vultr.VultrRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class VultrUiState(
    val hasKey: Boolean = false,
    val loading: Boolean = false,
    val account: VultrAccount? = null,
    val instances: List<VultrInstance> = emptyList(),
    val selectedInstanceId: String? = null,
    val mapped: Map<String, InstanceRegistry.Entry> = emptyMap(),
    /** 实例标签里带可跨设备读取的节点，无需本机 SSH 私钥 */
    val portable: Set<String> = emptySet(),
    val vpnRunning: Boolean = false,
    val autoStart: Boolean = false,
    val remindExit: Boolean = false,
    val regions: List<VultrRegion> = emptyList(),
    val regionsLoading: Boolean = false,
    val region: String = "icn",
    val importedKey: Boolean = false,
    val connectingInstanceId: String? = null,
    val pendingConnectGuid: String? = null,
    val vpnGranted: Boolean? = null,
    val logs: List<String> = emptyList(),
    val busyInstanceId: String? = null,
    val error: String? = null,
    val message: String? = null
) {
    val selectedInstance: VultrInstance?
        get() = instances.firstOrNull { it.id == selectedInstanceId }
            ?: instances.firstOrNull()

    val selectedEntry: InstanceRegistry.Entry?
        get() = selectedInstance?.id?.let { mapped[it] }

    /** Vultr 的 balance 为负数时表示可用充值 */
    val credit: Double
        get() = abs(account?.balance ?: 0.0)

    val pending: Double
        get() = account?.pendingCharges ?: 0.0

    val available: Double
        get() = credit - pending
}

class VultrViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(
        VultrUiState(
            hasKey = !SecurePrefs.getApiKey(application).isNullOrBlank(),
            autoStart = SecurePrefs.getBool(application, SecurePrefs.KEY_AUTO_START),
            remindExit = SecurePrefs.getBool(application, SecurePrefs.KEY_REMIND_EXIT),
            region = SecurePrefs.getString(application, SecurePrefs.KEY_REGION) ?: "icn",
            importedKey = SshKeyManager.hasImportedKey(application)
        )
    )
    val state: StateFlow<VultrUiState> = _state.asStateFlow()
    val deployState: StateFlow<DeployRepository.State> = DeployRepository.state

    init {
        DeployRepository.restore(application)
        registerServiceReceiver()
        if (_state.value.hasKey) {
            refresh()
            loadRegions()
        }
    }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (val key = intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING, AppConfig.MSG_STATE_START_SUCCESS -> {
                    _state.value = _state.value.copy(vpnRunning = true)
                    addLog("VPN 服务：已运行")
                }

                AppConfig.MSG_STATE_NOT_RUNNING, AppConfig.MSG_STATE_STOP_SUCCESS -> {
                    _state.value = _state.value.copy(vpnRunning = false)
                    addLog("VPN 服务：已停止")
                }

                AppConfig.MSG_STATE_START_FAILURE -> {
                    val content = intent.getStringExtra("content").orEmpty()
                    _state.value = _state.value.copy(
                        vpnRunning = false,
                        error = "VPN 启动失败：${content.ifBlank { "请确认已允许 VPN 授权" }}"
                    )
                    addLog("VPN 启动失败：$content")
                }

                AppConfig.MSG_STATE_START_PROGRESS -> {
                    addLog(intent.getStringExtra("content").orEmpty())
                }

                else -> addLog("VPN 服务消息：key=$key")
            }
        }
    }

    fun addLog(text: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + " " + text
        _state.value = _state.value.copy(
            logs = (_state.value.logs + line).takeLast(50)
        )
    }

    fun setVpnGranted(granted: Boolean) {
        _state.value = _state.value.copy(vpnGranted = granted)
        addLog(if (granted) "VPN 授权：已授权" else "VPN 授权：未授权")
    }

    private fun registerServiceReceiver() {
        val context = getApplication<Application>()
        runCatching {
            ContextCompat.registerReceiver(
                context,
                serviceReceiver,
                IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
                Utils.receiverFlags()
            )
            MessageHelper.sendMsg2Service(context, AppConfig.MSG_REGISTER_CLIENT, "")
        }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(serviceReceiver) }
        super.onCleared()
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
                loadRegions()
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
                val portable = sorted
                    .filter { PortableProfile.decode(it.tags) != null }
                    .mapNotNull { it.id }
                    .toSet()
                val current = _state.value.selectedInstanceId
                val selected = current?.takeIf { id -> sorted.any { it.id == id } }
                    ?: sorted.firstOrNull { mapped.containsKey(it.id) || portable.contains(it.id) }?.id
                    ?: sorted.firstOrNull()?.id
                _state.value = _state.value.copy(
                    loading = false,
                    hasKey = true,
                    account = account,
                    instances = sorted,
                    mapped = mapped,
                    portable = portable,
                    selectedInstanceId = selected
                )
                MessageHelper.sendMsg2Service(
                    getApplication(),
                    AppConfig.MSG_REGISTER_CLIENT,
                    ""
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(loading = false, error = humanError(e))
            }
        }
    }

    fun loadRegions() {
        val key = SecurePrefs.getApiKey(getApplication()) ?: return
        if (_state.value.regionsLoading) return
        viewModelScope.launch {
            _state.value = _state.value.copy(regionsLoading = true)
            try {
                val regions = withContext(Dispatchers.IO) { VultrApi.getRegions(key) }
                    .sortedWith(compareBy({ it.country ?: "" }, { it.city ?: "" }))
                _state.value = _state.value.copy(regions = regions, regionsLoading = false)
            } catch (_: Exception) {
                _state.value = _state.value.copy(regionsLoading = false)
            }
        }
    }

    fun selectRegion(regionId: String) {
        SecurePrefs.putString(getApplication(), SecurePrefs.KEY_REGION, regionId)
        _state.value = _state.value.copy(region = regionId)
    }

    fun selectInstance(instanceId: String) {
        _state.value = _state.value.copy(selectedInstanceId = instanceId)
    }

    fun createAndConnect() {
        startDeploy(connect = true)
    }

    /** 只新建并部署实例，不自动连接 VPN */
    fun createInstance() {
        startDeploy(connect = false)
    }

    private fun startDeploy(connect: Boolean) {
        val context = getApplication<Application>()
        val region = _state.value.region.takeIf { it.isNotBlank() } ?: "icn"
        try {
            val intent = Intent(context, VultrDeployService::class.java)
                .setAction(VultrDeployService.ACTION_START)
                .putExtra(VultrDeployService.EXTRA_REGION, region)
                .putExtra(VultrDeployService.EXTRA_CONNECT, connect)
            ContextCompat.startForegroundService(context, intent)
            addLog("部署：开始 connect=$connect region=$region")
            _state.value = _state.value.copy(
                message = if (connect) {
                    "正在创建并连接，请保持网络畅通"
                } else {
                    "正在新建实例，完成后可在列表中点连接"
                }
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(error = "启动部署失败：${e.message}")
        }
    }

    /**
     * 连接已有实例：本机有映射直接连接；
     * 其次读实例标签（任意设备可读）；最后才用本机私钥 SSH 读取并回写标签。
     */
    fun connectExisting(instanceId: String) {
        if (_state.value.connectingInstanceId != null) return
        val context = getApplication<Application>()
        val instance = _state.value.instances.firstOrNull { it.id == instanceId }
        if (instance == null) {
            _state.value = _state.value.copy(error = "实例不存在或已被销毁")
            return
        }
        val entry = InstanceRegistry.all(context)[instanceId]
        val localGuid = entry?.guid?.takeIf {
            it.isNotBlank() && MmkvManager.decodeServerConfig(it) != null
        }
        if (localGuid != null) {
            addLog("连接：使用本机已有节点 $localGuid")
            _state.value = _state.value.copy(
                pendingConnectGuid = localGuid,
                error = null,
                message = "正在连接…"
            )
            // 老实例首次连接时补写标签，之后其它设备无需私钥
            viewModelScope.launch { publishPortableTags(instance, entry?.link) }
            return
        }
        val ip = instance.mainIp?.takeIf { it.isNotBlank() }
        if (ip == null) {
            _state.value = _state.value.copy(error = "实例还没有 IP，请稍后再试")
            return
        }

        // 实例标签里已有节点：任何设备只要有同一个 API Key 就能直接连接
        val portableNode = PortableProfile.decode(instance.tags)
        if (portableNode != null) {
            viewModelScope.launch {
                _state.value = _state.value.copy(
                    connectingInstanceId = instanceId,
                    error = null,
                    message = "正在从实例标签读取节点…"
                )
                try {
                    val nodeLink = PortableProfile.toLink(portableNode.copy(ip = ip))
                    val remark = "Vultr ${instance.region ?: ""} $ip"
                    val guid = withContext(Dispatchers.IO) {
                        ProfileImporter.import(context, nodeLink, remark)
                    }
                    InstanceRegistry.put(
                        context,
                        instanceId,
                        InstanceRegistry.Entry(
                            guid = guid,
                            ip = ip,
                            region = instance.region,
                            label = instance.label,
                            link = nodeLink
                        )
                    )
                    addLog("连接：已从实例标签读取节点（跨设备）")
                    _state.value = _state.value.copy(
                        connectingInstanceId = null,
                        mapped = InstanceRegistry.all(context),
                        pendingConnectGuid = guid,
                        message = "已读取节点，正在连接"
                    )
                } catch (e: Exception) {
                    addLog("连接失败：${e.message?.take(80) ?: "标签解析失败"}")
                    _state.value = _state.value.copy(
                        connectingInstanceId = null,
                        error = "实例标签中的节点无法导入：${e.message?.take(120) ?: "未知错误"}"
                    )
                }
            }
            return
        }

        viewModelScope.launch {
            _state.value = _state.value.copy(
                connectingInstanceId = instanceId,
                error = null,
                message = "正在读取节点配置…"
            )
            try {
                val keys = listOfNotNull(
                    SecurePrefs.getSecret(context, SecurePrefs.KEY_SSH_PRIVATE),
                    SshKeyManager.importedPrivateKey(context)
                ).distinct()
                if (keys.isEmpty()) {
                    throw IllegalStateException("本机没有可用的 SSH 私钥")
                }
                addLog("连接：读取 $ip，可用私钥 ${keys.size} 个")
                val nodeLink = try {
                    withTimeout(60_000) {
                        var lastError: Exception? = null
                        var found: String? = null
                        for (key in keys) {
                            try {
                                found = withContext(Dispatchers.IO) {
                                    SshDeployer.fetchLink(ip, key)
                                }
                                break
                            } catch (e: Exception) {
                                lastError = e
                            }
                        }
                        found ?: throw (lastError ?: IllegalStateException("读取不到节点配置"))
                    }
                } catch (_: TimeoutCancellationException) {
                    throw IllegalStateException("读取节点超时，请检查实例网络，或改用粘贴链接")
                }
                val remark = "Vultr ${instance.region ?: ""} $ip"
                val guid = withContext(Dispatchers.IO) {
                    ProfileImporter.import(context, nodeLink, remark)
                }
                InstanceRegistry.put(
                    context,
                    instanceId,
                    InstanceRegistry.Entry(
                        guid = guid,
                        ip = ip,
                        region = instance.region,
                        label = instance.label,
                        link = nodeLink
                    )
                )
                // 回写实例标签，之后任意设备无需 SSH 私钥即可连接
                publishPortableTags(instance, nodeLink)
                addLog("连接：节点读取成功")
                _state.value = _state.value.copy(
                    connectingInstanceId = null,
                    mapped = InstanceRegistry.all(context),
                    pendingConnectGuid = guid,
                    message = "已读取节点，正在连接"
                )
            } catch (e: Exception) {
                addLog("连接失败：${e.message?.take(80) ?: "SSH 连接失败"}")
                _state.value = _state.value.copy(
                    connectingInstanceId = null,
                    error = "无法读取该实例的节点：请导入 Windows 私钥（vultr_proxy_key），或改用粘贴 vless 链接。\n" +
                        (e.message?.take(120) ?: "SSH 连接失败")
                )
            }
        }
    }

    /** 把节点写入实例标签，失败不影响连接 */
    private suspend fun publishPortableTags(instance: VultrInstance, link: String?) {
        val id = instance.id ?: return
        val ip = instance.mainIp?.takeIf { it.isNotBlank() } ?: return
        val apiKey = SecurePrefs.getApiKey(getApplication()) ?: return
        val node = link?.let { PortableProfile.fromLink(it, ip) } ?: return
        runCatching {
            withContext(Dispatchers.IO) {
                VultrApi.updateInstanceTags(
                    apiKey,
                    id,
                    PortableProfile.mergeTags(instance.tags, node)
                )
            }
        }.onSuccess {
            addLog("已写入实例标签，可跨设备连接")
            _state.value = _state.value.copy(portable = _state.value.portable + id)
        }.onFailure {
            addLog("写入实例标签失败：${it.message?.take(60) ?: "未知错误"}")
        }
    }

    fun consumePendingConnect() {
        if (_state.value.pendingConnectGuid != null) {
            _state.value = _state.value.copy(pendingConnectGuid = null)
        }
    }

    /** 导入 Windows 版 SSH 私钥；成功返回 null */
    fun importSshKey(content: String): String? {
        val error = SshKeyManager.importPrivateKey(getApplication(), content)
        _state.value = if (error == null) {
            _state.value.copy(
                importedKey = true,
                error = null,
                message = "SSH 私钥已导入，可读取已有实例的节点"
            )
        } else {
            _state.value.copy(error = error)
        }
        return error
    }

    fun clearImportedKey() {
        SshKeyManager.clearImportedKey(getApplication())
        _state.value = _state.value.copy(
            importedKey = false,
            message = "已删除导入的 SSH 私钥"
        )
    }

    /** 自动启动时优先连接已存在的本机实例，没有则新建。 */
    fun autoConnectGuid(): String? {
        val context = getApplication<Application>()
        val mapped = InstanceRegistry.all(context)
        val preferred = _state.value.selectedInstanceId?.let { mapped[it] }
        return (preferred ?: mapped.values.firstOrNull())?.guid
            ?.takeIf { it.isNotBlank() && MmkvManager.decodeServerConfig(it) != null }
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
            val context = getApplication<Application>()
            val guid = ProfileImporter.import(context, text, "导入的节点")
            // 按链接中的 IP 自动关联到云实例，便于后续直接连接
            val host = runCatching { Uri.parse(text).host }.getOrNull()
            val instance = _state.value.instances.firstOrNull {
                it.mainIp != null && it.mainIp == host
            }
            if (instance != null && instance.id != null) {
                val instanceId = instance.id
                InstanceRegistry.put(
                    context,
                    instanceId,
                    InstanceRegistry.Entry(
                        guid = guid,
                        ip = instance.mainIp,
                        region = instance.region,
                        label = instance.label,
                        link = text
                    )
                )
            }
            _state.value = _state.value.copy(
                message = "已导入节点，开始连接",
                mapped = InstanceRegistry.all(context)
            )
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
