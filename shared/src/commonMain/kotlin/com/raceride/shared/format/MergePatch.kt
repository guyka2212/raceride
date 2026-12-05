package com.raceride.shared.format

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** RFC 7386 JSON Merge Patch. */
object MergePatch {
    fun apply(target: JsonElement, patch: JsonElement): JsonElement {
        if (patch !is JsonObject) return patch
        val base = (target as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        for ((key, value) in patch) {
            if (value is JsonNull) base.remove(key)
            else base[key] = apply(base[key] ?: JsonNull, value)
        }
        return JsonObject(base)
    }
}
