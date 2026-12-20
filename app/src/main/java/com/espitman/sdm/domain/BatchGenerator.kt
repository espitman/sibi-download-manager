package com.espitman.sdm.domain

import com.espitman.sdm.network.DownloadFilenameResolver
import java.net.URI

internal data class BatchPart(val offset: Int, val digits: String, val label: String)
internal data class BatchSource(val parts: List<BatchPart>, val preferred: Int, val warning: String)
internal data class BatchRow(
    val index: Int, val url: String, val selected: Boolean = true,
    val overrideName: String = "", val original: String = "", val status: String = "",
)
internal data class BatchPreview(val row: BatchRow, val name: String, val error: String)
internal data class BatchReport(val remaining: List<BatchRow>, val added: Int)

internal object BatchGenerator {
    const val LIMIT = 100
    const val DEFAULT_PATTERN = "{name}{ext}"
    val tokens = listOf("{season}", "{episode}", "{index}", "{name}", "{ext}")
    private val marker = Regex("""(?i)(?:^|[^a-z0-9])S([0-9]+)[._ -]*E([0-9]+)""")
    private val number = Regex("[0-9]+")
    private val token = Regex("""\{(season|episode|index|name|ext)\}""")

    fun inspect(input: String): BatchSource {
        val url = input.trim()
        require(url.length <= 8192 && DownloadUrl.validate(url) is DownloadUrlResult.Valid) { "Enter one HTTP or HTTPS link" }
        val uri = URI(url)
        val start = uri.scheme.length + 3 + uri.rawAuthority.length
        val path = uri.rawPath
        val match = marker.find(path)
        val parts = mutableListOf<BatchPart>()
        var preferred = -1
        for (m in number.findAll(path)) {
            val pos = m.range.first
            if (m.value.length > 9 || path.substring((pos - 2).coerceAtLeast(0), pos).contains('%')) continue
            val label = when (pos) {
                match?.groups?.get(1)?.range?.first -> "Season"
                match?.groups?.get(2)?.range?.first -> "Episode"
                else -> path.substring((pos - 6).coerceAtLeast(0), pos).substringAfterLast('/') +
                    m.value + path.substring(m.range.last + 1).take(5).substringBefore('/')
            }
            if (label == "Episode") preferred = start + pos
            parts += BatchPart(start + pos, m.value, if (label in listOf("Season","Episode")) "$label · ${m.value}" else label)
        }
        // Query credentials and signatures are opaque. Only expose explicit numeric counters.
        val query = uri.rawQuery.orEmpty()
        for (m in Regex("""(?i)(?:^|&)(episode|ep|season|part|page|index|id)=([0-9]{1,9})(?=&|$)""").findAll(query)) {
            val digits = m.groups[2]!!
            parts += BatchPart(url.indexOf('?') + 1 + digits.range.first, digits.value, "${m.groupValues[1]} · ${digits.value}")
        }
        require(parts.isNotEmpty()) { "No editable number in this link" }
        require(parts.size <= 100) { "Too many numeric fields" }
        val warning = "Signed links may only work for the original file. Check links before adding."
        return BatchSource(parts, if (preferred >= 0) preferred else parts.first().offset, warning)
    }

    fun generate(input: String, offset: Int, from: String, to: String, step: String, exclusions: String): List<BatchRow> {
        val url = input.trim()
        val part = inspect(url).parts.singleOrNull { it.offset == offset } ?: error("Choose a number again")
        fun parse(text: String) = text.trim().toIntOrNull()?.takeIf { it in 0..999999999 }
            ?: throw IllegalArgumentException("Use numbers between 0 and 999999999")
        val first = parse(from)
        val last = parse(to)
        val stride = parse(step)
        require(stride > 0) { "Step must be positive" }
        val count = kotlin.math.abs(last - first) / stride + 1
        require(count <= LIMIT) { "Generate up to $LIMIT links at a time" }
        require(exclusions.length <= 1024) { "Too many exclusions" }
        val skip = exclusions.split(',', '،', ' ', '\n').filter(String::isNotBlank).map {
            val bounds = it.split('-')
            require(bounds.size <= 2) { "Use exclusions like 3, 5-7" }
            val a = parse(bounds.first())
            val b = parse(bounds.last())
            minOf(a,b)..maxOf(a,b)
        }
        val width = maxOf(part.digits.length, from.trim().length.takeIf { from.trim().startsWith('0') } ?: 0)
        require(width <= 9) { "Range input too long" }
        val values = (0 until count).map { first + it * (if (first > last) -stride else stride) }
            .filterNot { n -> skip.any { n in it } }
        require(values.isNotEmpty()) { "All numbers are excluded" }
        return values.mapIndexed { i, n ->
            BatchRow(i + 1, url.replaceRange(offset, offset + part.digits.length, n.toString().padStart(width, '0')))
        }
    }

    private fun filename(row: BatchRow, pattern: String): String {
        if (row.overrideName.isNotEmpty()) return row.overrideName
        val original = row.original.ifEmpty { DownloadFilenameResolver.resolveFilename(null, row.url) }
        val uri = URI(row.url)
        val parts = marker.find(uri.rawPath) ?: marker.find(original)
        fun counter(key: String) = Regex("(?i)(?:^|&)(?:$key)=([0-9]+)(?:&|$)").find(uri.rawQuery.orEmpty())?.groupValues?.get(1)
        val extension = original.lastIndexOf('.').takeIf { it > 0 } ?: original.length
        require(pattern.isNotBlank() && pattern.length <= 512 && token.replace(pattern, "").none { it == '{' || it == '}' }) {
            "Check the filename pattern"
        }
        return token.replace(pattern) {
            when (it.groupValues[1]) {
                "season" -> parts?.groupValues?.get(1) ?: counter("season") ?: error("Season missing")
                "episode" -> parts?.groupValues?.get(2) ?: counter("episode|ep") ?: error("Episode missing")
                "index" -> row.index.toString().padStart(2, '0')
                "name" -> original.take(extension)
                else -> original.drop(extension)
            }
        }
    }

    fun preview(rows: List<BatchRow>, pattern: String, history: Set<String> = emptySet(),
        occupied: Set<String> = emptySet()): List<BatchPreview> {
        require(rows.size <= LIMIT && rows.map { it.index }.distinct().size == rows.size &&
            rows.all { it.index in 1..LIMIT }) { "Invalid batch" }
        val urls = hashSetOf<String>()
        val names = occupied.mapTo(hashSetOf()) { it.lowercase() }
        return rows.map { row ->
            val url = row.url.trim()
            val valid = url.length <= 8192 && DownloadUrl.validate(url) is DownloadUrlResult.Valid
            val result = runCatching { if (valid) filename(row.copy(url = url), pattern) else "" }
            val name = result.getOrDefault("")
            val issue = when {
                !valid -> "Invalid URL"
                url in history -> "Already added"
                row.selected && !urls.add(url) -> "Duplicate link"
                result.isFailure -> result.exceptionOrNull()?.message ?: "Invalid pattern"
                !safeName(name) -> "Invalid filename or path"
                row.selected && !names.add(name.lowercase()) -> "Filename already used"
                else -> ""
            }
            BatchPreview(row.copy(url = url), name, issue)
        }
    }

    fun safeName(name: String) = name.isNotBlank() && name.toByteArray().size <= 255 &&
        !name.startsWith(".sdm-", true) && DownloadFilenameResolver.sanitize(name) == name
}
