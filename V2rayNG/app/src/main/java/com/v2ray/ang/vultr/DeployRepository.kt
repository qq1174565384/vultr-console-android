package com.v2ray.ang.vultr

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 部署状态机：前台服务写入，界面订阅；同时落盘，退出页面后回来还能看到进度。
 */
object DeployRepository {
    data class State(
        val running: Boolean = false,
        val step: String = "",
        val detail: String = "",
        val instanceId: String? = null,
        val guid: String? = null,
        val error: String? = null,
        val done: Boolean = false,
        val connected: Boolean = true
    )

    private const val PREF_KEY = "deploy_state"
    private val gson = Gson()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    var cancelRequested: Boolean = false
        private set

    fun restore(context: Context) {
        if (_state.value.running || _state.value.step.isNotEmpty()) return
        val raw = SecurePrefs.prefs(context).getString(PREF_KEY, null) ?: return
        val saved = runCatching { gson.fromJson(raw, State::class.java) }.getOrNull() ?: return
        _state.value = if (saved.running) {
            saved.copy(running = false, error = "上次部署已中断，请在实例列表中检查")
        } else {
            saved
        }
    }

    fun begin(context: Context) {
        cancelRequested = false
        set(context, State(running = true, step = "准备中", detail = ""))
    }

    fun step(context: Context, step: String, detail: String = "") {
        val current = _state.value
        set(
            context,
            current.copy(
                running = true,
                step = step,
                detail = detail,
                error = null,
                done = false
            )
        )
    }

    fun complete(context: Context, guid: String, connected: Boolean = true) {
        set(
            context,
            _state.value.copy(
                running = false,
                done = true,
                guid = guid,
                connected = connected,
                step = "完成",
                detail = if (connected) "已导入节点并连接" else "实例已创建，可在列表中连接",
                error = null
            )
        )
    }

    fun fail(context: Context, message: String) {
        set(context, _state.value.copy(running = false, error = message))
    }

    fun dismiss(context: Context) {
        set(context, _state.value.copy(error = null, done = false, step = "", detail = ""))
    }

    fun requestCancel() {
        cancelRequested = true
    }

    private fun set(context: Context, state: State) {
        _state.value = state
        SecurePrefs.prefs(context).edit().putString(PREF_KEY, gson.toJson(state)).apply()
    }
}
