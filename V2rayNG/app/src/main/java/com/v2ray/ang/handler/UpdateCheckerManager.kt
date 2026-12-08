package com.v2ray.ang.handler

import com.v2ray.ang.dto.CheckUpdateResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object UpdateCheckerManager {
    suspend fun checkForUpdate(includePreRelease: Boolean = false): CheckUpdateResult =
        withContext(Dispatchers.IO) {
            // 派生版使用独立版本号，禁用上游更新检查，避免引导安装官方 v2rayNG 而签名冲突
            CheckUpdateResult(hasUpdate = false)
        }
}
