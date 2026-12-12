package io.tehred5pade.frontporch.data.innertube

import org.json.JSONArray
import org.json.JSONObject

/**
 * Robust JSON extraction helpers that prevent JSONException, ClassCastException,
 * or NullPointerException when YouTube updates its internal API response schemas.
 */
fun JSONObject?.safeString(vararg path: String): String {
    if (this == null) return ""
    var current: Any? = this
    for (key in path) {
        current = when (current) {
            is JSONObject -> current.opt(key)
            is JSONArray -> key.toIntOrNull()?.let { current.opt(it) } ?: return ""
            else -> return ""
        }
    }
    return current?.toString()?.takeIf { it != "null" && it != "undefined" } ?: ""
}

fun JSONObject?.safeInt(vararg path: String, default: Int = 0): Int {
    return safeString(*path).toIntOrNull() ?: default
}

fun JSONObject?.safeLong(vararg path: String, default: Long = 0L): Long {
    return safeString(*path).toLongOrNull() ?: default
}

fun JSONObject?.safeObject(key: String): JSONObject? {
    return runCatching { this?.optJSONObject(key) }.getOrNull()
}

fun JSONObject?.safeArray(key: String): JSONArray? {
    return runCatching { this?.optJSONArray(key) }.getOrNull()
}
