package com.closetalker.android.update

/**
 * Semantic Version 2.0.0 representation supporting optional leading `v`/`V`,
 * pre-release identifiers, and ignored build metadata (`+...`).
 */
data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        major.compareTo(other.major).let { if (it != 0) return it }
        minor.compareTo(other.minor).let { if (it != 0) return it }
        patch.compareTo(other.patch).let { if (it != 0) return it }

        // Per SemVer 2.0.0 §11: a release version has higher precedence than a pre-release version.
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1

        val commonCount = minOf(preRelease.size, other.preRelease.size)
        for (i in 0 until commonCount) {
            val cmp = comparePreReleaseIdentifier(preRelease[i], other.preRelease[i])
            if (cmp != 0) return cmp
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    override fun toString(): String = buildString {
        append(major).append('.').append(minor).append('.').append(patch)
        if (preRelease.isNotEmpty()) {
            append('-').append(preRelease.joinToString("."))
        }
    }

    companion object {
        private val SEMVER_REGEX = Regex(
            "^v?(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z.-]+)?$",
            RegexOption.IGNORE_CASE,
        )

        fun parse(raw: String?): SemanticVersion? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val match = SEMVER_REGEX.matchEntire(trimmed) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            val preReleaseRaw = match.groupValues[4]
            val preRelease = if (preReleaseRaw.isEmpty()) {
                emptyList()
            } else {
                val parts = preReleaseRaw.split('.')
                // SemVer §9: numeric pre-release identifiers must not include leading zeros.
                if (parts.any { it.isEmpty() || (it.length > 1 && it[0] == '0' && it.all(Char::isDigit)) }) {
                    return null
                }
                parts
            }
            return SemanticVersion(
                major = major,
                minor = minor,
                patch = patch,
                preRelease = preRelease,
            )
        }

        /**
         * Returns true if [candidateVersion] parses cleanly and is strictly newer than [installedVersion].
         */
        fun isNewerThan(installedVersion: String?, candidateVersion: String?): Boolean {
            val installed = parse(installedVersion) ?: return false
            val candidate = parse(candidateVersion) ?: return false
            return candidate > installed
        }

        private fun comparePreReleaseIdentifier(a: String, b: String): Int {
            val aNumeric = a.all(Char::isDigit)
            val bNumeric = b.all(Char::isDigit)
            return when {
                aNumeric && bNumeric -> {
                    val aBig = a.toBigInteger()
                    val bBig = b.toBigInteger()
                    aBig.compareTo(bBig)
                }
                aNumeric -> -1 // Numeric identifiers always have lower precedence than non-numeric.
                bNumeric -> 1
                else -> a.compareTo(b)
            }
        }
    }
}
