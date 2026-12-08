package com.v2ray.ang.vultr

import android.content.Context
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CancellationException

/**
 * 通过 SSH 上传并执行部署脚本，然后轮询服务器上生成的 vless 链接。
 * 部署在服务器后台运行，手机切后台或锁屏不会中断安装。
 */
object SshDeployer {

    class DeployException(message: String) : Exception(message)

    fun waitForSsh(host: String, timeoutMs: Long = 90_000, isCancelled: () -> Boolean = { false }): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isCancelled()) throw CancellationException()
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, 22), 3000)
                    return true
                }
            } catch (_: Exception) {
                Thread.sleep(5000)
            }
        }
        return false
    }

    fun deploy(
        context: Context,
        host: String,
        privateKeyPem: String,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit
    ): String {
        val jsch = JSch()
        jsch.addIdentity("vultr", privateKeyPem.toByteArray(), null, null)
        val session = jsch.getSession("root", host, 22)
        session.setConfig("StrictHostKeyChecking", "no")
        session.setServerAliveInterval(15000)
        session.connect(25000)
        try {
            uploadScript(context, session)
            onProgress("安装 Xray（约 1-2 分钟）")
            exec(
                session,
                "chmod +x /root/deploy-server.sh && " +
                    "SKIP_WINDOWS_CLIENT=1 nohup bash /root/deploy-server.sh >/root/deploy.log 2>&1 & echo started"
            )

            val sftp = session.openChannel("sftp") as ChannelSftp
            sftp.connect(10000)
            try {
                val deadline = System.currentTimeMillis() + 8 * 60 * 1000
                var round = 0
                while (System.currentTimeMillis() < deadline) {
                    if (isCancelled()) throw CancellationException()
                    val link = readFile(sftp, "/root/proxy-client/vless-link.txt")
                    if (!link.isNullOrBlank()) {
                        return link.trim().lineSequence().first { it.isNotBlank() }
                    }
                    if (round % 6 == 0) {
                        val tail = exec(session, "tail -n 3 /root/deploy.log 2>/dev/null")
                            .trim().lineSequence().lastOrNull { it.isNotBlank() }
                        if (!tail.isNullOrBlank()) onProgress(tail.take(120))
                    }
                    round++
                    Thread.sleep(5000)
                }
                val tail = exec(session, "tail -n 20 /root/deploy.log 2>/dev/null")
                throw DeployException("部署超时。\n${tail.takeLast(600)}")
            } finally {
                runCatching { sftp.disconnect() }
            }
        } finally {
            runCatching { session.disconnect() }
        }
    }

    /**
     * 读取已有实例上的 vless 节点链接（Windows 版部署的实例同样适用）。
     * 优先 SFTP 读取 vless-link.txt，失败再用 shell cat 兜底。
     */
    fun fetchLink(host: String, privateKeyPem: String): String {
        val jsch = JSch()
        jsch.addIdentity("vultr-fetch", privateKeyPem.toByteArray(), null, null)
        val session = jsch.getSession("root", host, 22)
        session.setConfig("StrictHostKeyChecking", "no")
        session.setServerAliveInterval(15000)
        session.connect(20000)
        try {
            val sftp = session.openChannel("sftp") as ChannelSftp
            sftp.connect(8000)
            try {
                val link = readFile(sftp, "/root/proxy-client/vless-link.txt")
                    ?.lineSequence()?.map { it.trim() }
                    ?.firstOrNull { it.startsWith("vless://") }
                if (!link.isNullOrBlank()) return link
            } finally {
                runCatching { sftp.disconnect() }
            }
            val output = exec(session, "cat /root/proxy-client/vless-link.txt 2>/dev/null")
            val link = output.lineSequence().map { it.trim() }
                .firstOrNull { it.startsWith("vless://") }
            if (!link.isNullOrBlank()) return link
            throw DeployException("实例上没有找到节点配置，可能不是由本工具部署的")
        } finally {
            runCatching { session.disconnect() }
        }
    }

    private fun uploadScript(context: Context, session: Session) {
        val bytes = context.assets.open("deploy-server.sh").use { it.readBytes() }
        val sftp = session.openChannel("sftp") as ChannelSftp
        sftp.connect(10000)
        try {
            sftp.put(ByteArrayInputStream(bytes), "/root/deploy-server.sh")
        } finally {
            runCatching { sftp.disconnect() }
        }
    }

    private fun readFile(sftp: ChannelSftp, path: String): String? = try {
        sftp.get(path).use { String(it.readBytes(), Charsets.UTF_8) }
    } catch (_: SftpException) {
        null
    }

    private fun exec(session: Session, command: String): String {
        val channel = session.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        channel.setInputStream(null)
        val err = ByteArrayOutputStream()
        channel.setErrStream(err)
        val input = channel.inputStream
        channel.connect(10000)
        val output = try {
            input.readBytes()
        } finally {
            runCatching { channel.disconnect() }
        }
        return String(output, Charsets.UTF_8) + String(err.toByteArray(), Charsets.UTF_8)
    }
}
