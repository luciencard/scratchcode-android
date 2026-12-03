package app.maxygame.scratchcode.engine

import kotlin.math.abs
import kotlin.math.floor

/** Conversions de valeurs, comme dans Scratch (tout peut être nombre, texte ou booléen). */
object V {
    fun num(v: Any?): Double = when (v) {
        is Double -> if (v.isNaN()) 0.0 else v
        is Int -> v.toDouble()
        is Long -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> {
            val t = v.trim()
            if (t.isEmpty()) 0.0 else t.toDoubleOrNull()?.takeIf { !it.isNaN() } ?: when (t) {
                "Infinity" -> Double.POSITIVE_INFINITY
                "-Infinity" -> Double.NEGATIVE_INFINITY
                else -> 0.0
            }
        }
        null -> 0.0
        else -> num(v.toString())
    }

    fun str(v: Any?): String = when (v) {
        is Double -> fmt(v)
        is Int, is Long -> v.toString()
        is Boolean -> if (v) "true" else "false"
        null -> ""
        else -> v.toString()
    }

    fun fmt(d: Double): String = when {
        d.isNaN() -> "NaN"
        d == Double.POSITIVE_INFINITY -> "Infinity"
        d == Double.NEGATIVE_INFINITY -> "-Infinity"
        d == floor(d) && abs(d) < 1e16 -> d.toLong().toString()
        else -> {
            val s = d.toString()
            if (s.contains('E')) s.replace("E", "e") else s
        }
    }

    fun bool(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is Double -> v != 0.0 && !v.isNaN()
        is Int -> v != 0
        is String -> !(v.isEmpty() || v == "0" || v.equals("false", ignoreCase = true))
        null -> false
        else -> bool(v.toString())
    }

    private fun isNumeric(v: Any?): Boolean = when (v) {
        is Double, is Int, is Long -> true
        is Boolean -> true
        is String -> v.isNotBlank() && v.trim().toDoubleOrNull() != null
        else -> false
    }

    /** Comparaison Scratch : numérique si les deux sont des nombres, sinon texte sans tenir compte des majuscules. */
    fun compare(a: Any?, b: Any?): Int {
        if (isNumeric(a) && isNumeric(b)) return num(a).compareTo(num(b))
        return str(a).lowercase().compareTo(str(b).lowercase())
    }

    fun equal(a: Any?, b: Any?): Boolean = compare(a, b) == 0

    fun isWhole(v: Any?): Boolean = when (v) {
        is Double -> v == floor(v)
        is String -> !v.contains('.') && v.trim().toDoubleOrNull() != null
        else -> true
    }
}
