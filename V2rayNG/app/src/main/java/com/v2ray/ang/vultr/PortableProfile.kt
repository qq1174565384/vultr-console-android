package com.v2ray.ang.vultr

import android.util.Base64
import com.v2ray.ang.fmt.VlessFmt

/**
 * 把节点压缩成紧凑字符串写入 Vultr 实例标签（tags），
 * 任意设备只要持有同一个 Vultr API Key 就能读取并连接，不依赖 SSH 私钥。
 *
 * 标签格式：pgw1.<序号>.<总数>.<分片>，每片 48 字符，兼容常见的标签长度限制。
 * 内容格式：1|ip|port|uuid|pbk|sid|sni（Base64 URL-Safe，无填充）
 */
object PortableProfile {
    private const val PREFIX = "pgw1."
    private const val VERSION = "1"
    private const val CHUNK = 48
    private val TAG_RE = Regex("^pgw1\\.(\\d+)\\.(\\d+)\\.([A-Za-z0-9_-]+)$")

    data class Node(
        val ip: String,
        val port: String,
        val uuid: String,
        val publicKey: String,
        val shortId: String,
        val sni: String
    )

    fun encode(node: Node): List<String> {
        val payload = listOf(
            VERSION, node.ip, node.port, node.uuid, node.publicKey, node.shortId, node.sni
        ).joinToString("|")
        val encoded = Base64.encodeToString(
            payload.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val chunks = encoded.chunked(CHUNK)
        return chunks.mapIndexed { index, chunk ->
            "$PREFIX${index + 1}.${chunks.size}.$chunk"
        }
    }

    fun decode(tags: List<String>?): Node? {
        val pieces = sortedMapOf<Int, String>()
        var total = -1
        tags.orEmpty().forEach { tag ->
            val match = TAG_RE.find(tag) ?: return@forEach
            val index = match.groupValues[1].toIntOrNull() ?: return@forEach
            val count = match.groupValues[2].toIntOrNull() ?: return@forEach
            if (total == -1) {
                total = count
            } else if (total != count) {
                return null
            }
            pieces[index] = match.groupValues[3]
        }
        if (total <= 0 || pieces.size != total) return null
        val encoded = StringBuilder()
        for (index in 1..total) {
            encoded.append(pieces[index] ?: return null)
        }
        return try {
            val payload = String(
                Base64.decode(
                    encoded.toString(),
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                ),
                Charsets.UTF_8
            )
            val parts = payload.split('|')
            if (parts.size != 7 || parts[0] != VERSION) {
                null
            } else {
                Node(
                    ip = parts[1],
                    port = parts[2],
                    uuid = parts[3],
                    publicKey = parts[4],
                    shortId = parts[5],
                    sni = parts[6]
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 保留实例上原有的非节点标签，替换掉旧的 pgw1 分片 */
    fun mergeTags(existing: List<String>?, node: Node): List<String> =
        existing.orEmpty().filterNot { it.startsWith(PREFIX) } + encode(node)

    fun toLink(node: Node): String =
        "vless://${node.uuid}@${node.ip}:${node.port}?encryption=none&security=reality" +
            "&sni=${node.sni}&fp=chrome&pbk=${node.publicKey}&sid=${node.shortId}" +
            "&type=tcp&flow=xtls-rprx-vision#vps-${node.ip}"

    fun fromLink(link: String, ip: String): Node? {
        val config = VlessFmt.parse(link) ?: return null
        val node = Node(
            ip = ip,
            port = config.serverPort.orEmpty(),
            uuid = config.password.orEmpty(),
            publicKey = config.publicKey.orEmpty(),
            shortId = config.shortId.orEmpty(),
            sni = config.sni.orEmpty()
        )
        return node.takeIf {
            it.port.isNotBlank() && it.uuid.isNotBlank() && it.publicKey.isNotBlank()
        }
    }
}
