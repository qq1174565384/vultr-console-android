package com.v2ray.ang.vultr

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class VultrAccount(
    @SerializedName("email") val email: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("balance") val balance: Double = 0.0,
    @SerializedName("pending_charges") val pendingCharges: Double = 0.0
)

data class VultrInstance(
    @SerializedName("id") val id: String? = null,
    @SerializedName("label") val label: String? = null,
    @SerializedName("status") val status: String? = null,
    @SerializedName("main_ip") val mainIp: String? = null,
    @SerializedName("region") val region: String? = null,
    @SerializedName("plan") val plan: String? = null,
    @SerializedName("os") val os: String? = null,
    @SerializedName("date_created") val dateCreated: String? = null,
    @SerializedName("tags") val tags: List<String>? = null
)

data class VultrPlan(
    @SerializedName("id") val id: String? = null,
    @SerializedName("locations") val locations: List<String>? = null,
    @SerializedName("monthly_cost") val monthlyCost: Double = 0.0
)

data class VultrRegion(
    @SerializedName("id") val id: String? = null,
    @SerializedName("city") val city: String? = null,
    @SerializedName("country") val country: String? = null,
    @SerializedName("continent") val continent: String? = null
)

data class VultrOs(
    @SerializedName("id") val id: Int = 0,
    @SerializedName("name") val name: String? = null
)

data class VultrSshKey(
    @SerializedName("id") val id: String? = null,
    @SerializedName("name") val name: String? = null
)

object VultrApi {
    private const val BASE = "https://api.vultr.com/v2"
    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    class VultrException(message: String, val statusCode: Int = 0) : Exception(message)

    private fun request(key: String, method: String, path: String, body: JsonObject? = null): JsonObject {
        val builder = Request.Builder()
            .url(BASE + path)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((body ?: JsonObject()).toString().toRequestBody(jsonMedia))
            "PATCH" -> builder.patch((body ?: JsonObject()).toString().toRequestBody(jsonMedia))
            else -> throw IllegalArgumentException("unsupported method $method")
        }
        client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val detail = try {
                    val obj = JsonParser.parseString(text).asJsonObject
                    obj.get("error")?.asString ?: obj.get("message")?.asString ?: text
                } catch (_: Exception) {
                    text
                }
                throw VultrException(
                    if (detail.isBlank()) "HTTP ${resp.code}" else detail,
                    resp.code
                )
            }
            if (text.isBlank()) return JsonObject()
            return try {
                JsonParser.parseString(text).asJsonObject
            } catch (_: Exception) {
                JsonObject()
            }
        }
    }

    private fun <T> parseList(root: JsonObject, field: String, clazz: Class<T>): List<T> {
        val arr = root.get(field)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return arr.mapNotNull { runCatching { gson.fromJson(it, clazz) }.getOrNull() }
    }

    fun getAccount(key: String): VultrAccount =
        gson.fromJson(
            request(key, "GET", "/account").getAsJsonObject("account") ?: JsonObject(),
            VultrAccount::class.java
        )

    fun getInstances(key: String): List<VultrInstance> =
        parseList(request(key, "GET", "/instances"), "instances", VultrInstance::class.java)

    fun getInstance(key: String, id: String): VultrInstance? {
        val obj = request(key, "GET", "/instances/$id").getAsJsonObject("instance") ?: return null
        return gson.fromJson(obj, VultrInstance::class.java)
    }

    fun deleteInstance(key: String, id: String) {
        request(key, "DELETE", "/instances/$id")
    }

    /** 覆盖实例标签（Vultr PATCH 的 tags 是整体替换） */
    fun updateInstanceTags(key: String, id: String, tags: List<String>) {
        val body = JsonObject().apply {
            add("tags", com.google.gson.JsonArray().apply { tags.forEach { add(it) } })
        }
        request(key, "PATCH", "/instances/$id", body)
    }

    fun getPlans(key: String): List<VultrPlan> =
        parseList(request(key, "GET", "/plans?per_page=500"), "plans", VultrPlan::class.java)

    fun getRegions(key: String): List<VultrRegion> =
        parseList(request(key, "GET", "/regions?per_page=500"), "regions", VultrRegion::class.java)

    fun getOsList(key: String): List<VultrOs> =
        parseList(request(key, "GET", "/os?per_page=500"), "os", VultrOs::class.java)

    fun getSshKeys(key: String): List<VultrSshKey> =
        parseList(request(key, "GET", "/ssh-keys?per_page=500"), "ssh_keys", VultrSshKey::class.java)

    fun createSshKey(key: String, name: String, publicKey: String): VultrSshKey {
        val body = JsonObject().apply {
            addProperty("name", name)
            addProperty("ssh_key", publicKey)
        }
        val obj = request(key, "POST", "/ssh-keys", body).getAsJsonObject("ssh_key")
            ?: throw VultrException("Vultr 未返回 SSH Key")
        return gson.fromJson(obj, VultrSshKey::class.java)
    }

    fun createInstance(
        key: String,
        region: String,
        plan: String,
        osId: Int,
        label: String,
        sshKeyId: String
    ): VultrInstance {
        val body = JsonObject().apply {
            addProperty("region", region)
            addProperty("plan", plan)
            addProperty("os_id", osId)
            addProperty("label", label)
            addProperty("hostname", label)
            addProperty("enable_ipv6", false)
            add("sshkey_id", com.google.gson.JsonArray().apply { add(sshKeyId) })
        }
        val obj = request(key, "POST", "/instances", body).getAsJsonObject("instance")
            ?: throw VultrException("Vultr 未返回实例信息")
        return gson.fromJson(obj, VultrInstance::class.java)
    }
}
