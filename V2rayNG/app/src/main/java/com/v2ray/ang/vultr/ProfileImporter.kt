package com.v2ray.ang.vultr

import android.content.Context
import com.v2ray.ang.fmt.VlessFmt
import com.v2ray.ang.handler.MmkvManager
import java.util.UUID

/**
 * 把部署脚本生成的 vless 链接导入 v2rayNG 的节点库，并选中该节点。
 */
object ProfileImporter {
    fun import(context: Context, link: String, remark: String): String {
        val config = VlessFmt.parse(link)
            ?: throw IllegalArgumentException("节点链接解析失败")
        config.remarks = remark
        val guid = UUID.randomUUID().toString()
        MmkvManager.encodeServerConfig(guid, config)
        MmkvManager.setSelectServer(guid)
        return guid
    }
}
