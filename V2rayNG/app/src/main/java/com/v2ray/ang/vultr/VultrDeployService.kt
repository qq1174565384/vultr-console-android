package com.v2ray.ang.vultr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.ui.mobile.vultr.VultrActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.CancellationException

/**
 * 前台部署服务：创建实例 → 等待就绪 → SSH 部署 → 导入节点 → 启动 VPN。
 * 使用 dataSync 前台服务，进度通过通知与页面状态同时展示。
 */
class VultrDeployService : Service() {

    companion object {
        const val ACTION_START = "com.v2ray.ang.vultr.action.START"
        const val ACTION_CANCEL = "com.v2ray.ang.vultr.action.CANCEL"
        const val EXTRA_REGION = "region"
        const val EXTRA_CONNECT = "connect"

        private const val CHANNEL_ID = "vultr_deploy"
        private const val NOTIFICATION_ID = 0x56554c54
        private const val PLAN = "vc2-1c-1gb"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            DeployRepository.requestCancel()
            if (job?.isActive != true) {
                stopSelf()
                return START_NOT_STICKY
            }
            startForeground(NOTIFICATION_ID, buildNotification("正在取消", "等待当前步骤结束"))
            updateNotification("正在取消", "等待当前步骤结束")
            return START_NOT_STICKY
        }

        if (job?.isActive == true) {
            startForeground(NOTIFICATION_ID, buildNotification("部署中", "已有部署正在进行"))
            return START_NOT_STICKY
        }

        val region = intent?.getStringExtra(EXTRA_REGION)
            ?: SecurePrefs.getString(this, SecurePrefs.KEY_REGION)
            ?: "icn"
        val connect = intent?.getBooleanExtra(EXTRA_CONNECT, true) ?: true
        startForeground(NOTIFICATION_ID, buildNotification("准备部署", "正在准备"))
        DeployRepository.begin(this)
        job = scope.launch { runDeploy(region, connect) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runDeploy(region: String, connect: Boolean) {
        val power = getSystemService(PowerManager::class.java)
        val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vultr:deploy")
        wakeLock.acquire(45 * 60 * 1000L)
        try {
            val key = SecurePrefs.getApiKey(this)
                ?: throw IllegalStateException("未配置 Vultr API Key")

            setStep("准备 SSH 密钥", "首次使用会在本机生成密钥")
            val sshKey = withContext(Dispatchers.IO) {
                SshKeyManager.ensure(this@VultrDeployService, key)
            }

            var targetIp: String? = null
            var targetId: String? = null
            var targetLabel = ""
            var attempt = 0
            while (attempt < 3 && targetIp == null) {
                attempt++
                checkCancelled()
                setStep(if (attempt == 1) "创建实例" else "重新创建实例", "第 $attempt 次尝试，机房 $region")
                val osId = withContext(Dispatchers.IO) { findDebianOs(key) }
                targetLabel = "proxygw-" + randomSuffix()
                val created = withContext(Dispatchers.IO) {
                    VultrApi.createInstance(key, region, PLAN, osId, targetLabel, sshKey.sshKeyId)
                }
                val createdId = created.id
                    ?: throw IllegalStateException("Vultr 未返回实例 ID")
                targetId = createdId
                setStep("等待实例就绪", "通常需要 1-3 分钟")
                val ip = withContext(Dispatchers.IO) { waitActive(key, createdId) }
                    ?: throw IllegalStateException("实例 10 分钟仍未就绪，请稍后再试")
                setStep("等待 SSH", "$ip:22")
                val sshReady = withContext(Dispatchers.IO) {
                    SshDeployer.waitForSsh(ip, 90_000) { DeployRepository.cancelRequested }
                }
                if (sshReady) {
                    targetIp = ip
                } else {
                    setStep("IP 不可用", "22 端口不通，销毁后重新创建")
                    withContext(Dispatchers.IO) {
                        runCatching { VultrApi.deleteInstance(key, createdId) }
                    }
                    targetId = null
                }
            }
            val ip = targetIp
                ?: throw IllegalStateException("连续 3 个 IP 的 22 端口都不通，请换个机房再试")
            val instanceId = targetId
                ?: throw IllegalStateException("实例 ID 丢失，请重试")

            setStep("上传部署脚本", ip)
            val link = withContext(Dispatchers.IO) {
                SshDeployer.deploy(
                    this@VultrDeployService,
                    ip,
                    sshKey.privateKeyPem,
                    { DeployRepository.cancelRequested }
                ) { message -> setStep("安装 Xray", message) }
            }
            checkCancelled()

            setStep("导入节点", "写入节点列表")
            val guid = withContext(Dispatchers.IO) {
                ProfileImporter.import(this@VultrDeployService, link, "Vultr $region $ip")
            }
            InstanceRegistry.put(
                this,
                instanceId,
                InstanceRegistry.Entry(
                    guid = guid,
                    ip = ip,
                    region = region,
                    label = targetLabel,
                    link = link
                )
            )

            // 把节点写入实例标签，其它设备（Windows/安卓）用同一 API Key 即可直接连接
            setStep("写入实例标签", "供其它设备直接读取")
            runCatching {
                val node = PortableProfile.fromLink(link, ip)
                if (node != null) {
                    withContext(Dispatchers.IO) {
                        VultrApi.updateInstanceTags(
                            key,
                            instanceId,
                            PortableProfile.mergeTags(emptyList(), node)
                        )
                    }
                }
            }.onSuccess {
                setStep("写入实例标签", "已写入，可跨设备连接")
            }.onFailure {
                setStep("写入实例标签", "跳过：${it.message?.take(40) ?: "写入失败"}")
            }

            if (connect) {
                setStep("启动 VPN", "正在连接 $ip")
                val startOk = withContext(Dispatchers.Main) {
                    runCatching {
                        LauncherManager.startService(this@VultrDeployService, guid)
                    }.getOrElse { false }
                }
                DeployRepository.complete(this, guid, connected = true)
                updateNotification(
                    if (startOk) "部署完成" else "部署完成，VPN 未启动",
                    if (startOk) "已连接 $ip" else "请在 App 内点「只开代理」"
                )
            } else {
                setStep("创建完成", "实例已创建，可在列表中点连接")
                DeployRepository.complete(this, guid, connected = false)
                updateNotification("实例已创建", "可稍后在列表中连接")
            }
        } catch (e: CancellationException) {
            DeployRepository.fail(this, "已取消部署；实例不会自动销毁，计费仍在继续")
            updateNotification("已取消", "实例未销毁，可在列表里销毁")
        } catch (e: Exception) {
            DeployRepository.fail(this, humanError(e))
            updateNotification("部署失败", e.message ?: "未知错误")
        } finally {
            runCatching {
                if (wakeLock.isHeld) wakeLock.release()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun findDebianOs(key: String): Int {
        val list = VultrApi.getOsList(key)
        val os = list.firstOrNull { it.name == "Debian 12 x64" }
            ?: list.firstOrNull { it.name?.startsWith("Debian 12") == true }
            ?: throw IllegalStateException("Vultr 没有可用的 Debian 12 镜像")
        return os.id
    }

    private fun waitActive(key: String, instanceId: String): String? {
        repeat(40) {
            checkCancelled()
            val instance = runCatching { VultrApi.getInstance(key, instanceId) }.getOrNull()
            val ip = instance?.mainIp
            if (instance?.status == "active" && !ip.isNullOrBlank() && ip != "0.0.0.0") {
                return ip
            }
            Thread.sleep(15_000)
        }
        return null
    }

    private fun checkCancelled() {
        if (DeployRepository.cancelRequested) throw CancellationException("cancelled")
    }

    private fun setStep(step: String, detail: String) {
        DeployRepository.step(this, step, detail)
        updateNotification(step, detail)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Vultr 部署",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, VultrActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VultrDeployService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vultr_24dp)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .addAction(0, "取消", cancelIntent)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(title, text))
        }
    }

    private fun randomSuffix(): String {
        val bytes = ByteArray(2)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun humanError(e: Exception): String = when (e) {
        is VultrApi.VultrException -> when (e.statusCode) {
            401 -> "API Key 无效或已过期"
            403 -> "API Key 没有权限"
            else -> "Vultr API 错误：${e.message}"
        }

        is SshDeployer.DeployException -> e.message ?: "部署失败"
        else -> e.message ?: e.javaClass.simpleName
    }
}
