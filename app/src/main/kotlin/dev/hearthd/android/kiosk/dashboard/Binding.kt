package dev.hearthd.android.kiosk.dashboard

import org.json.JSONArray
import org.json.JSONObject

/**
 * A template field value that is either a literal (baked into the template) or a
 * slot bound to the live [state] blob. Slots are written as a single-key object,
 * `{"$": "dotted.path"}` for the value at the path or `{"$@": "dotted.path"}` for
 * the value along with the path; anything else is a literal.
 *
 * This is what lets a state-only change re-render in place: the template tree is
 * parsed once, and each [Ref] is re-resolved against the current state on every
 * recomposition without touching the tree.
 */
sealed interface Binding {
    /** A constant value carried by the template itself. */
    data class Literal(val value: Any?) : Binding

    /** A slot resolved from state by dotted path, e.g. `hallway_light.endpoints`. */
    data class Ref(val path: String) : Binding

    /**
     * A slot resolved to `{"key": path, "value": …}`, for a widget that needs the
     * name of what it is bound to as well, to command it. The value is null when
     * the path isn't present.
     */
    data class KeyedRef(val path: String) : Binding

    /** Resolve to the underlying value, or null if a [Ref] path isn't present. */
    fun resolve(state: JSONObject): Any? = when (this) {
        is Literal -> value.takeUnless { it == JSONObject.NULL }
        is Ref -> resolvePath(state, path)
        is KeyedRef -> JSONObject()
            .put("key", path)
            .put("value", resolvePath(state, path) ?: JSONObject.NULL)
    }

    companion object {
        /**
         * Interpret a raw JSON field value: a lone `{"$": "path"}` object is a
         * [Ref] and a lone `{"$@": "path"}` a [KeyedRef]; everything else
         * (including other objects) is a [Literal].
         */
        fun of(value: Any?): Binding {
            if (value is JSONObject && value.length() == 1) {
                val ref = value.opt("\$")
                if (ref is String) return Ref(ref)
                val keyedRef = value.opt("\$@")
                if (keyedRef is String) return KeyedRef(keyedRef)
            }
            return Literal(value)
        }
    }
}

/** Resolve and coerce to a String, or null when absent. */
fun Binding.resolveString(state: JSONObject): String? = when (val v = resolve(state)) {
    null, JSONObject.NULL -> null
    is String -> v
    else -> v.toString()
}

/** Resolve to a JSON object (the shape widgets like weather read fields from), or null. */
fun Binding.resolveObject(state: JSONObject): JSONObject? = resolve(state) as? JSONObject

/** Resolve and coerce to a Double, or null when absent or non-numeric. */
fun Binding.resolveDouble(state: JSONObject): Double? = when (val v = resolve(state)) {
    null, JSONObject.NULL -> null
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

/**
 * Resolve and coerce to a Boolean, or null when absent or unintelligible. The
 * spellings accepted beyond a JSON boolean are the ones a home-automation state
 * blob actually carries: an on/off string, or a 0/1 attribute read straight off
 * a cluster.
 */
fun Binding.resolveBoolean(state: JSONObject): Boolean? = when (val v = resolve(state)) {
    null, JSONObject.NULL -> null
    is Boolean -> v
    is Number -> v.toDouble() != 0.0
    is String -> when (v.lowercase()) {
        "true", "on", "1", "yes" -> true
        "false", "off", "0", "no" -> false
        else -> null
    }
    else -> null
}

/**
 * Walk a dotted path through nested objects and arrays, whose items go by index.
 * Returns null on any missing segment.
 */
private fun resolvePath(state: JSONObject, path: String): Any? {
    var current: Any? = state
    for (segment in path.split('.')) {
        current = when (current) {
            is JSONObject -> current.opt(segment)
            is JSONArray -> segment.toIntOrNull()?.let(current::opt)
            else -> null
        }
        if (current == null || current == JSONObject.NULL) return null
    }
    return current
}
