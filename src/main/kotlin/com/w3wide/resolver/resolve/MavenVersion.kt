package com.w3wide.resolver.resolve

import java.util.Locale

class MavenVersion(val raw: String) : Comparable<MavenVersion> {
    private val parts: List<Part> = tokenize(raw)

    val baseVersion: String by lazy {
        val out = StringBuilder()
        for (i in raw.indices) {
            val ch = raw[i]
            if (ch == '.') {
                if (i + 1 < raw.length && !raw[i + 1].isDigit()) break
                out.append(ch)
            } else if (ch.isDigit()) {
                out.append(ch)
            } else {
                break
            }
        }
        out.toString().ifEmpty { raw }
    }

    val isAndroidVariant: Boolean
        get() = raw.contains("-android", ignoreCase = true)

    val isJreVariant: Boolean
        get() = raw.contains("-jre", ignoreCase = true)

    override fun compareTo(other: MavenVersion): Int {
        return compareInternal(this, other, preferAndroid = false)
    }

    fun compareAndroidFirst(other: MavenVersion): Int {
        return compareInternal(this, other, preferAndroid = true)
    }

    override fun equals(other: Any?): Boolean =
        other is MavenVersion && compareTo(other) == 0

    override fun hashCode(): Int {
        var result = 1
        for (part in parts) {
            val partHash = when (part) {
                is Part.Numeric -> part.value.hashCode()
                is Part.Text -> {
                    val lower = part.value.lowercase(Locale.US)
                    SPECIAL_MEANINGS[lower] ?: lower.hashCode()
                }
            }
            result = 31 * result + partHash
        }
        return result
    }

    override fun toString(): String = raw

    private sealed class Part {
        data class Numeric(val value: Long) : Part()
        data class Text(val value: String) : Part()
    }

    companion object {
        private val SPECIAL_MEANINGS = mapOf(
            "dev" to -1,
            "alpha" to -2,
            "a" to -2,
            "beta" to -3,
            "b" to -3,
            "milestone" to -4,
            "m" to -4,
            "rc" to 1,
            "cr" to 1,
            "snapshot" to 2,
            "final" to 3,
            "ga" to 4,
            "release" to 5,
            "sp" to 6
        )

        fun compareAndroidFirst(a: String, b: String): Int =
            MavenVersion(a).compareAndroidFirst(MavenVersion(b))

        private fun compareInternal(a: MavenVersion, b: MavenVersion, preferAndroid: Boolean): Int {
            if (preferAndroid && a.baseVersion == b.baseVersion) {
                if (a.isAndroidVariant && b.isJreVariant) return 1
                if (a.isJreVariant && b.isAndroidVariant) return -1
            }

            val max = minOf(a.parts.size, b.parts.size)
            for (i in 0 until max) {
                val pa = a.parts[i]
                val pb = b.parts[i]
                val cmp = compareParts(pa, pb)
                if (cmp != 0) return cmp
            }

            return when {
                a.parts.size == b.parts.size -> 0
                a.parts.size > b.parts.size -> trailingSign(a.parts[b.parts.size])
                else -> -trailingSign(b.parts[a.parts.size])
            }
        }

        private fun trailingSign(extra: Part): Int = when (extra) {
            is Part.Numeric -> 1
            is Part.Text -> {
                val meaning = SPECIAL_MEANINGS[extra.value.lowercase(Locale.US)] ?: 0
                when {
                    meaning >= 3 -> 1
                    else -> -1
                }
            }
        }

        private fun compareParts(a: Part, b: Part): Int = when {
            a is Part.Numeric && b is Part.Numeric -> a.value.compareTo(b.value)
            a is Part.Numeric && b is Part.Text -> 1
            a is Part.Text && b is Part.Numeric -> -1
            a is Part.Text && b is Part.Text -> {
                val la = a.value.lowercase(Locale.US)
                val lb = b.value.lowercase(Locale.US)
                val ma = SPECIAL_MEANINGS[la]
                val mb = SPECIAL_MEANINGS[lb]
                when {
                    ma != null && mb != null -> ma.compareTo(mb)
                    ma != null -> ma.compareTo(0)
                    mb != null -> 0.compareTo(mb)
                    else -> la.compareTo(lb)
                }
            }
            else -> 0
        }

        private fun tokenize(version: String): List<Part> {
            val result = mutableListOf<Part>()
            val buf = StringBuilder()
            var inDigits: Boolean? = null

            fun flush() {
                if (buf.isEmpty()) return
                val token = buf.toString()
                buf.setLength(0)
                val num = token.toLongOrNull()
                if (num != null) result.add(Part.Numeric(num))
                else result.add(Part.Text(token))
            }

            for (ch in version) {
                if (ch == '.' || ch == '_' || ch == '-' || ch == '+') {
                    flush()
                    inDigits = null
                    continue
                }
                val isDigit = ch.isDigit()
                if (inDigits != null && inDigits != isDigit) {
                    flush()
                }
                buf.append(ch)
                inDigits = isDigit
            }
            flush()
            return result
        }
    }
}

object VersionRangeSelector {
    fun isDynamic(version: String): Boolean {
        val v = version.trim()
        return v.equals("RELEASE", ignoreCase = true) ||
            v.equals("LATEST", ignoreCase = true) ||
            v.startsWith("latest.", ignoreCase = true) ||
            v.endsWith("+") ||
            (v.startsWith("[") || v.startsWith("(")) && (v.endsWith("]") || v.endsWith(")"))
    }

    fun selectBest(selector: String, available: List<String>): String? {
        if (available.isEmpty()) return null
        val trimmed = selector.trim()

        if (trimmed.equals("RELEASE", ignoreCase = true) || trimmed.equals("latest.release", ignoreCase = true)) {
            return available
                .filterNot { it.endsWith("-SNAPSHOT", ignoreCase = true) }
                .maxWithOrNull { a, b -> MavenVersion.compareAndroidFirst(a, b) }
        }
        if (trimmed.equals("LATEST", ignoreCase = true) || trimmed.equals("latest.integration", ignoreCase = true)) {
            return available.maxWithOrNull { a, b -> MavenVersion.compareAndroidFirst(a, b) }
        }
        if (trimmed.endsWith("+")) {
            val prefix = trimmed.dropLast(1)
            return available
                .filter { prefix.isEmpty() || it.startsWith(prefix) }
                .maxWithOrNull { a, b -> MavenVersion.compareAndroidFirst(a, b) }
        }
        if ((trimmed.startsWith("[") || trimmed.startsWith("(")) &&
            (trimmed.endsWith("]") || trimmed.endsWith(")")) &&
            trimmed.length >= 3
        ) {
            return selectFromUnion(trimmed, available)
        }
        return trimmed.takeIf { it in available } ?: available.lastOrNull()
    }

    private fun selectFromUnion(range: String, available: List<String>): String? {
        val intervals = INTERVAL_REGEX.findAll(range).map { it.value.trim() }.toList()
        if (intervals.isEmpty()) return null
        return available
            .filter { candidate -> intervals.any { interval -> matchesInterval(interval, candidate) } }
            .maxWithOrNull { a, b -> MavenVersion.compareAndroidFirst(a, b) }
    }

    private val INTERVAL_REGEX = Regex("""[\[(][^\]\)]*[\])]""")

    private fun matchesInterval(interval: String, candidateStr: String): Boolean {
        val lowerInclusive = interval.startsWith("[")
        val upperInclusive = interval.endsWith("]")
        val inner = interval.substring(1, interval.length - 1).trim()
        if (!inner.contains(',')) {
            return candidateStr == inner
        }

        val comma = inner.indexOf(',')
        val lowerRaw = inner.substring(0, comma).trim()
        val upperRaw = inner.substring(comma + 1).trim()
        val lower = lowerRaw.takeIf { it.isNotEmpty() }?.let(::MavenVersion)
        val upper = upperRaw.takeIf { it.isNotEmpty() }?.let(::MavenVersion)

        if (lower != null && upper != null && lowerInclusive && upperInclusive && lowerRaw == upperRaw) {
            return candidateStr == lowerRaw
        }

        val candidate = MavenVersion(candidateStr)
        val meetsLower = lower == null || if (lowerInclusive) {
            candidate.compareTo(lower) >= 0
        } else {
            candidate.compareTo(lower) > 0
        }
        val meetsUpper = upper == null || if (upperInclusive) {
            candidate.compareTo(upper) <= 0
        } else {
            candidate.compareTo(upper) < 0 && !candidateStr.startsWith(upperRaw)
        }
        return meetsLower && meetsUpper
    }
}
