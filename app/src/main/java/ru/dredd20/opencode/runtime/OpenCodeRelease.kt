package ru.dredd20.opencode.runtime

import org.json.JSONArray

/**
 * Official OpenCode CLI builds (glibc linux-arm64 / linux-x64).
 *
 * The installed version is no longer a compile-time constant. [resolve] picks the
 * highest semver `vX.Y.Z` from `anomalyco/opencode` releases that has the asset
 * for the current ABI. GitHub's `/releases/latest` is ignored: it still points at
 * `v1.19.6` while `v2.4.3` (and later) are already published.
 *
 * Hashes: prefer the asset `digest` field (`sha256:…`) from the GitHub API
 * (verified present on v2.4.3). If it is missing, download `SHA256SUMS` (or
 * `checksums.txt`). A release without a checksum is never installed; [resolve]
 * then falls back to the pinned [FALLBACK_VERSION].
 */
object OpenCodeRelease {
    const val FALLBACK_VERSION = "2.4.3"

    /** Pinned fallback only. The installed CLI version is whatever [resolve] picked (or this, if the API failed). */
    const val VERSION = FALLBACK_VERSION

    const val REPO = "anomalyco/opencode"
    const val RELEASES_API = "https://api.github.com/repos/$REPO/releases?per_page=20"
    const val ACCEPT = "application/vnd.github+json"
    const val USER_AGENT = "OpenCode-Mobile"

    private val TAG_RE = Regex("""^v(\d+)\.(\d+)\.(\d+)$""")
    private val SHA_RE = Regex("^[0-9a-f]{64}$")
    private val SUM_NAMES = setOf("SHA256SUMS", "SHA256SUMS.txt", "checksums.txt", "sha256sums.txt")

    data class Artifact(val name: String, val sha256: String, val arch: String)

    data class ParsedRelease(
        val version: String,
        val downloadUrl: String,
        val sha256: String?,
        val sha256SumsUrl: String?,
    )

    enum class Source { Api, Fallback }

    data class Resolved(
        val version: String,
        val artifact: Artifact,
        val url: String,
        val source: Source,
        val note: String? = null,
    ) {
        fun cacheFileName(): String = cacheFileName(version, artifact.name)
    }

    /** Pinned sha256 for v2.4.3, checked against the GitHub asset digest and SHA256SUMS on 2026-12-02. */
    val LINUX_X64 = Artifact(
        name = "opencode-linux-x64.tar.gz",
        sha256 = "1bf509e8055b00693bf14d1623fd74712a7c6c107565e2acf38044944e7535d7",
        arch = "amd64",
    )
    val LINUX_ARM64 = Artifact(
        name = "opencode-linux-arm64.tar.gz",
        sha256 = "6c7390a391917b0c241a1530b2efb40ac7255d9a2c49dd363f5c7dc8178adaeb",
        arch = "arm64",
    )

    fun forAbi(abi: String): Artifact? = when (abi) {
        "arm64-v8a" -> LINUX_ARM64
        "x86_64" -> LINUX_X64
        else -> null
    }

    fun url(artifact: Artifact, version: String = FALLBACK_VERSION): String =
        "https://github.com/$REPO/releases/download/v$version/${artifact.name}"

    fun cacheFileName(version: String, artifactName: String): String =
        "opencode-$version-$artifactName"

    fun parseSemver(tag: String): Triple<Int, Int, Int>? {
        val m = TAG_RE.matchEntire(tag.trim()) ?: return null
        return Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }

    fun compareSemver(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int =
        compareValuesBy(a, b, { it.first }, { it.second }, { it.third })

    /** Accepts `sha256:<64 hex>`, any case. Returns lowercase hex or null. */
    fun parseDigest(digest: String?): String? {
        val raw = digest?.trim() ?: return null
        val parts = raw.split(':', limit = 2)
        if (parts.size != 2) return null
        if (!parts[0].equals("sha256", ignoreCase = true)) return null
        val hex = parts[1].trim().lowercase()
        return hex.takeIf { SHA_RE.matches(it) }
    }

    fun parseSha256Sums(text: String, assetName: String): String? {
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) continue
            val hex = parts[0].lowercase()
            if (!SHA_RE.matches(hex)) continue
            val file = parts[1].trim().removePrefix("*")
            if (file == assetName || file.endsWith("/$assetName")) return hex
        }
        return null
    }

    /**
     * Pick the highest semver release that has [assetName]. Skips drafts, prereleases,
     * and tags that are not `vX.Y.Z` (e.g. `process-daemon-v0.6.0`).
     * [ParsedRelease.sha256] comes from the asset `digest` when present.
     */
    fun selectLatest(releasesJson: String, assetName: String): ParsedRelease? {
        val trimmed = releasesJson.trim()
        if (!trimmed.startsWith("[")) return null
        val arr = try {
            JSONArray(trimmed)
        } catch (_: Exception) {
            return null
        }
        var bestVer: Triple<Int, Int, Int>? = null
        var best: ParsedRelease? = null
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val tag = r.optString("tag_name", "")
            val ver = parseSemver(tag) ?: continue
            val assets = r.optJSONArray("assets") ?: continue
            var url: String? = null
            var digest: String? = null
            var sumsUrl: String? = null
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                val name = a.optString("name", "")
                if (name == assetName) {
                    url = a.optString("browser_download_url", "").takeIf { it.isNotBlank() }
                    digest = parseDigest(a.optString("digest", "").ifBlank { null })
                }
                if (name in SUM_NAMES) {
                    sumsUrl = a.optString("browser_download_url", "").takeIf { it.isNotBlank() }
                }
            }
            if (url == null) continue
            if (bestVer == null || compareSemver(ver, bestVer) > 0) {
                bestVer = ver
                best = ParsedRelease(
                    version = tag.removePrefix("v"),
                    downloadUrl = url,
                    sha256 = digest,
                    sha256SumsUrl = sumsUrl,
                )
            }
        }
        return best
    }

    fun fallback(abi: String, note: String? = null): Resolved? {
        val art = forAbi(abi) ?: return null
        return Resolved(
            version = FALLBACK_VERSION,
            artifact = art,
            url = url(art, FALLBACK_VERSION),
            source = Source.Fallback,
            note = note,
        )
    }

    /**
     * Resolve the latest official CLI for [abi]. [fetchText] is called with the URL and
     * headers (`Accept`, `User-Agent`). Exceptions or a missing checksum fall back to
     * the pinned [FALLBACK_VERSION].
     */
    fun resolve(abi: String, fetchText: (url: String, headers: Map<String, String>) -> String?): Resolved? {
        val base = forAbi(abi) ?: return null
        val headers = mapOf("Accept" to ACCEPT, "User-Agent" to USER_AGENT)
        val fallbackNoteApi = "github api unavailable"
        val body = try {
            fetchText(RELEASES_API, headers)
        } catch (_: Exception) {
            null
        }
        if (body.isNullOrBlank()) return fallback(abi, fallbackNoteApi)
        val picked = selectLatest(body, base.name)
            ?: return fallback(abi, "no matching release in github api")
        var sha = picked.sha256
        val sumsUrl = picked.sha256SumsUrl
        if (sha.isNullOrBlank() && !sumsUrl.isNullOrBlank()) {
            val sums = try {
                fetchText(sumsUrl, headers)
            } catch (_: Exception) {
                null
            }
            sha = sums?.let { parseSha256Sums(it, base.name) }
        }
        if (sha.isNullOrBlank()) {
            return fallback(abi, "latest ${picked.version} has no digest or SHA256SUMS")
        }
        return Resolved(
            version = picked.version,
            artifact = base.copy(sha256 = sha),
            url = picked.downloadUrl,
            source = Source.Api,
        )
    }

}

object MinFreeSpace {
    /** Ubuntu base + official CLI (~240 MiB on disk) + apt packages + headroom. */
    const val MEGABYTES = 2500L
}
