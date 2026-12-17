package dev.blazelight.p4oc.data.remote.dto

import kotlinx.serialization.json.jsonObject

fun ModelDto.reasoningEfforts(): List<String> {
    val variants = variants ?: variant ?: options?.get("variants")?.jsonObject ?: options?.get("variant")?.jsonObject
    return variants?.keys.orEmpty().toList()
}

/** The integer this effort stands for, whether the variant id is already numeric or a named alias. */
fun ModelEffortDto?.valueFor(effort: String?): Int? =
    effort?.toIntOrNull() ?: effort?.let { this?.aliases?.get(it) }

/** How an effort is shown on the selector: `medium (62)` for an alias, the raw id otherwise. */
fun ModelEffortDto?.labelFor(effort: String?): String {
    val value = effort?.toIntOrNull()
    val alias = if (value == null) null else this?.aliases?.entries?.firstOrNull { it.value == value }?.key
    return when {
        effort == null -> "default"
        alias != null -> "$alias ($effort)"
        else -> effort
    }
}

/** The variant id to select for a slider position, preferring the named alias when one maps to it. */
fun ModelEffortDto?.selectionFor(value: Int): String =
    this?.aliases?.entries?.firstOrNull { it.value == value }?.key ?: value.toString()

private val EFFORT_ORDER = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

private fun effortRank(effort: String): Int {
    val index = EFFORT_ORDER.indexOf(effort.lowercase())
    return if (index >= 0) index else -1
}

/** The highest reasoning effort the model advertises, used when the user has not chosen one. */
fun ModelDto.defaultMaxEffort(): String? {
    val efforts = reasoningEfforts()
    val control = effort
    val integer = control?.integer
    val integerMax = when {
        integer == null -> null
        integer.max.toString() in efforts -> integer.max.toString()
        else -> control.aliases.entries.firstOrNull { it.value == integer.max && it.key in efforts }?.key
    }
    val named = control?.values?.filter { it in efforts }?.takeIf { it.isNotEmpty() }
        ?: efforts.filter { it.toIntOrNull() == null }
    val known = named.filter { it.lowercase() in EFFORT_ORDER }
    val namedMax = when {
        named.isEmpty() -> efforts.mapNotNull { it.toIntOrNull() }.maxOrNull()?.let { it.toString() }
        known.isNotEmpty() -> known.maxByOrNull { effortRank(it) }
        else -> named.last()
    }
    return integerMax ?: namedMax
}
