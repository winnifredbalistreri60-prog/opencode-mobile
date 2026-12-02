package ru.dredd20.opencode.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeReleaseTest {

    private val arm = "opencode-linux-arm64.tar.gz"
    private val x64 = "opencode-linux-x64.tar.gz"
    private val sha243Arm = "6c7390a391917b0c241a1530b2efb40ac7255d9a2c49dd363f5c7dc8178adaeb"
    private val sha243X64 = "1bf509e8055b00693bf14d1623fd74712a7c6c107565e2acf38044944e7535d7"

    private fun asset(name: String, url: String, digest: String? = null) = buildString {
        append("""{"name":"$name","browser_download_url":"$url"""")
        if (digest != null) append(""","digest":"$digest"""")
        append("}")
    }

    private fun release(
        tag: String,
        assets: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
    ) = """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[$assets]}"""

    private fun api(vararg releases: String) = "[${releases.joinToString(",")}]"

    @Test
    fun selectLatestPrefersMaxSemverOverStaleLatest() {
        val json = api(
            release(
                "v1.19.6",
                asset(arm, "https://github.com/anomalyco/opencode/releases/download/v1.19.6/$arm", "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
            ),
            release(
                "v2.4.3",
                asset(arm, "https://github.com/anomalyco/opencode/releases/download/v2.4.3/$arm", "sha256:$sha243Arm") + "," +
                    asset("SHA256SUMS", "https://github.com/anomalyco/opencode/releases/download/v2.4.3/SHA256SUMS"),
            ),
        )
        val picked = OpenCodeRelease.selectLatest(json, arm)!!
        assertEquals("2.4.3", picked.version)
        assertEquals("https://github.com/anomalyco/opencode/releases/download/v2.4.3/$arm", picked.downloadUrl)
        assertEquals(sha243Arm, picked.sha256)
        assertEquals("https://github.com/anomalyco/opencode/releases/download/v2.4.3/SHA256SUMS", picked.sha256SumsUrl)
        assertTrue(OpenCodeRelease.compareSemver(Triple(2, 4, 3), Triple(1, 19, 6)) > 0)
    }

    @Test
    fun selectLatestSkipsNonSemverDraftPrereleaseAndMissingAsset() {
        val json = api(
            release("process-daemon-v0.6.0", asset(arm, "https://example/process/$arm", "sha256:$sha243Arm")),
            release("v9.9.9", asset(arm, "https://example/draft/$arm", "sha256:$sha243Arm"), draft = true),
            release("v8.8.8", asset(arm, "https://example/pre/$arm", "sha256:$sha243Arm"), prerelease = true),
            release("v2.4.2", asset(x64, "https://example/x64/$x64", "sha256:$sha243X64")),
            release("v2.4.3", asset(arm, "https://example/ok/$arm", "sha256:$sha243Arm")),
        )
        val picked = OpenCodeRelease.selectLatest(json, arm)!!
        assertEquals("2.4.3", picked.version)
        assertEquals("https://example/ok/$arm", picked.downloadUrl)
        assertNull(OpenCodeRelease.selectLatest(json, "opencode-linux-riscv64.tar.gz"))
    }

    @Test
    fun parseDigestAndSha256Sums() {
        assertEquals(sha243Arm, OpenCodeRelease.parseDigest("sha256:$sha243Arm"))
        assertEquals(sha243Arm, OpenCodeRelease.parseDigest("SHA256:${sha243Arm.uppercase()}"))
        assertNull(OpenCodeRelease.parseDigest(null))
        assertNull(OpenCodeRelease.parseDigest(""))
        assertNull(OpenCodeRelease.parseDigest("sha512:$sha243Arm"))
        assertNull(OpenCodeRelease.parseDigest("sha256:abc"))
        val sums = """
            # comment
            $sha243Arm  $arm
            $sha243X64 *$x64
        """.trimIndent()
        assertEquals(sha243Arm, OpenCodeRelease.parseSha256Sums(sums, arm))
        assertEquals(sha243X64, OpenCodeRelease.parseSha256Sums(sums, x64))
        assertNull(OpenCodeRelease.parseSha256Sums(sums, "missing.tar.gz"))
    }

    @Test
    fun cacheFileNameIsVersioned() {
        assertEquals(
            "opencode-2.4.3-opencode-linux-arm64.tar.gz",
            OpenCodeRelease.cacheFileName("2.4.3", arm),
        )
        val resolved = OpenCodeRelease.fallback("arm64-v8a")!!
        assertEquals("opencode-2.4.3-opencode-linux-arm64.tar.gz", resolved.cacheFileName())
        assertEquals(OpenCodeRelease.Source.Fallback, resolved.source)
        assertEquals(sha243Arm, resolved.artifact.sha256)
    }

    @Test
    fun resolveUsesDigestFromApi() {
        val json = api(
            release("v1.19.6", asset(arm, "https://example/v1.19.6/$arm", "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")),
            release("v2.4.3", asset(arm, "https://example/v2.4.3/$arm", "sha256:$sha243Arm")),
        )
        var fetched = listOf<String>()
        val resolved = OpenCodeRelease.resolve("arm64-v8a") { url, headers ->
            fetched = fetched + url
            assertEquals(OpenCodeRelease.ACCEPT, headers["Accept"])
            assertEquals(OpenCodeRelease.USER_AGENT, headers["User-Agent"])
            if (url == OpenCodeRelease.RELEASES_API) json else error("unexpected $url")
        }!!
        assertEquals("2.4.3", resolved.version)
        assertEquals(OpenCodeRelease.Source.Api, resolved.source)
        assertEquals(sha243Arm, resolved.artifact.sha256)
        assertEquals("https://example/v2.4.3/$arm", resolved.url)
        assertEquals(listOf(OpenCodeRelease.RELEASES_API), fetched)
    }

    @Test
    fun resolveFetchesSha256SumsWhenDigestMissing() {
        val sumsUrl = "https://example/v2.5.0/SHA256SUMS"
        val json = api(
            release(
                "v2.5.0",
                asset(x64, "https://example/v2.5.0/$x64") + "," + asset("SHA256SUMS", sumsUrl),
            ),
        )
        val resolved = OpenCodeRelease.resolve("x86_64") { url, _ ->
            when (url) {
                OpenCodeRelease.RELEASES_API -> json
                sumsUrl -> "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  $x64\n"
                else -> error("unexpected $url")
            }
        }!!
        assertEquals("2.5.0", resolved.version)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", resolved.artifact.sha256)
        assertEquals(OpenCodeRelease.Source.Api, resolved.source)
        assertEquals(x64, resolved.artifact.name)
    }

    @Test
    fun resolveFallsBackWhenApiFailsOrChecksumMissing() {
        val fbArm = OpenCodeRelease.resolve("arm64-v8a") { _, _ -> throw RuntimeException("rate limit") }!!
        assertEquals("2.4.3", fbArm.version)
        assertEquals(OpenCodeRelease.Source.Fallback, fbArm.source)
        assertEquals(sha243Arm, fbArm.artifact.sha256)
        assertTrue(fbArm.url.endsWith("/v2.4.3/$arm"))
        assertEquals("github api unavailable", fbArm.note)

        val noArray = OpenCodeRelease.resolve("x86_64") { _, _ -> """{"message":"API rate limit exceeded"}""" }!!
        assertEquals(OpenCodeRelease.Source.Fallback, noArray.source)
        assertEquals(sha243X64, noArray.artifact.sha256)

        val noHash = api(release("v2.5.0", asset(arm, "https://example/v2.5.0/$arm")))
        val fbNoHash = OpenCodeRelease.resolve("arm64-v8a") { _, _ -> noHash }!!
        assertEquals(OpenCodeRelease.Source.Fallback, fbNoHash.source)
        assertEquals("2.4.3", fbNoHash.version)
        assertEquals("latest 2.5.0 has no digest or SHA256SUMS", fbNoHash.note)

        assertNull(OpenCodeRelease.resolve("armeabi-v7a") { _, _ -> "[]" })
    }

    @Test
    fun fallbackPinsVerified243Hashes() {
        assertEquals("2.4.3", OpenCodeRelease.FALLBACK_VERSION)
        assertEquals("2.4.3", OpenCodeRelease.VERSION)
        assertEquals(sha243Arm, OpenCodeRelease.LINUX_ARM64.sha256)
        assertEquals(sha243X64, OpenCodeRelease.LINUX_X64.sha256)
        assertEquals(OpenCodeRelease.LINUX_ARM64, OpenCodeRelease.forAbi("arm64-v8a"))
        assertEquals(OpenCodeRelease.LINUX_X64, OpenCodeRelease.forAbi("x86_64"))
        assertNull(OpenCodeRelease.forAbi("armeabi-v7a"))
        assertNull(OpenCodeRelease.parseSemver("process-daemon-v0.6.0"))
        assertEquals(Triple(2, 4, 3), OpenCodeRelease.parseSemver("v2.4.3"))
    }
}
