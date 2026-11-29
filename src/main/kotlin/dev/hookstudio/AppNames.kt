package dev.hookstudio

internal data class AppNames(val english: String = "", val chinese: String = "", val defaultLabel: String = "") {
    fun bestLabel(packageName: String): String = listOf(english, chinese, defaultLabel)
        .firstOrNull { it.isNotBlank() }
        ?: packageName

    fun displayLabel(packageName: String): String = listOf(english, chinese, defaultLabel)
        .filter { it.isNotBlank() }
        .distinct()
        .ifEmpty { listOf(packageName) }
        .joinToString(" / ")
}

internal fun parseAppNames(badging: String): AppNames {
    val labels = badging.lineSequence().mapNotNull { line ->
        Regex("^application-label(?:-([^:]+))?:'(.*)'$").matchEntire(line.trim())?.let {
            it.groupValues[1].lowercase() to it.groupValues[2].trim()
        }
    }.filter { it.second.isNotBlank() }.toMap()
    val default = labels[""].orEmpty()
    val english = labels["en"] ?: labels["en-us"] ?: labels["en-gb"]
        ?: labels.entries.firstOrNull { it.key.startsWith("en-") || it.key.startsWith("en_") }?.value
        ?: default.takeIf { value -> value.any(Char::isLetter) && value.none { it.code in 0x3400..0x9FFF } }.orEmpty()
    val chinese = labels["zh-cn"] ?: labels["zh"] ?: labels["zh-tw"]
        ?: labels.entries.firstOrNull { it.key.startsWith("zh-") || it.key.startsWith("zh_") }?.value
        ?: default.takeIf { value -> value.any { it.code in 0x3400..0x9FFF } }.orEmpty()
    return AppNames(english, chinese, default)
}
