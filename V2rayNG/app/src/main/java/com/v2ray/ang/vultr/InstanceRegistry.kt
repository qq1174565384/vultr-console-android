package com.v2ray.ang.vultr

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 记录 App 创建的实例与 v2rayNG 节点 guid 的对应关系，销毁实例时同步删除节点。
 */
object InstanceRegistry {
    private const val PREF_KEY = "instance_map"
    private val gson = Gson()

    data class Entry(
        val guid: String? = null,
        val ip: String? = null,
        val region: String? = null,
        val label: String? = null,
        val link: String? = null
    )

    fun all(context: Context): LinkedHashMap<String, Entry> {
        val raw = SecurePrefs.prefs(context).getString(PREF_KEY, null) ?: return LinkedHashMap()
        return try {
            val type = object : TypeToken<LinkedHashMap<String, Entry>>() {}.type
            gson.fromJson<LinkedHashMap<String, Entry>>(raw, type) ?: LinkedHashMap()
        } catch (_: Exception) {
            LinkedHashMap()
        }
    }

    fun guidOf(context: Context, instanceId: String): String? =
        all(context)[instanceId]?.guid?.takeIf { it.isNotBlank() }

    fun put(context: Context, instanceId: String, entry: Entry) {
        val map = all(context)
        map[instanceId] = entry
        SecurePrefs.prefs(context).edit().putString(PREF_KEY, gson.toJson(map)).apply()
    }

    fun remove(context: Context, instanceId: String) {
        val map = all(context)
        if (map.remove(instanceId) != null) {
            SecurePrefs.prefs(context).edit().putString(PREF_KEY, gson.toJson(map)).apply()
        }
    }

    fun clear(context: Context) {
        SecurePrefs.prefs(context).edit().remove(PREF_KEY).apply()
    }
}
