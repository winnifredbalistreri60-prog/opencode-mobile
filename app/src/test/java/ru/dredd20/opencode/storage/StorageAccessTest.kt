package ru.dredd20.opencode.storage

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dredd20.opencode.phone.PhoneProtocol
import ru.dredd20.opencode.phone.PhoneRequest
import ru.dredd20.opencode.phone.PhoneResponse
import ru.dredd20.opencode.runtime.ProotCommand
import ru.dredd20.opencode.runtime.ProotLayout
import java.nio.file.Files

class StorageAccessTest {
    @Test
    fun hasAccessUsesManagerOnApi30() {
        assertTrue(StorageAccess.hasAccess(30, isExternalStorageManager = true, readGranted = false, writeGranted = false))
        assertFalse(StorageAccess.hasAccess(30, isExternalStorageManager = false, readGranted = true, writeGranted = true))
        assertTrue(StorageAccess.hasAccess(35, isExternalStorageManager = true, readGranted = false, writeGranted = false))
        assertTrue(StorageAccess.usesAllFilesAccess(30))
        assertTrue(StorageAccess.usesAllFilesAccess(33))
    }

    @Test
    fun hasAccessUsesRuntimePermissionsOnApi29() {
        assertTrue(StorageAccess.hasAccess(29, isExternalStorageManager = false, readGranted = true, writeGranted = true))
        assertFalse(StorageAccess.hasAccess(29, isExternalStorageManager = true, readGranted = true, writeGranted = false))
        assertFalse(StorageAccess.hasAccess(26, isExternalStorageManager = false, readGranted = true, writeGranted = false))
        assertFalse(StorageAccess.usesAllFilesAccess(29))
        assertFalse(StorageAccess.usesAllFilesAccess(26))
    }

    @Test
    fun bindsOnlyWhenAccessAndDirectoryExist() {
        val granted = StorageAccess.binds(hasAccess = true, externalDir = "/storage/emulated/0", dirExists = true)
        assertEquals(
            listOf("/storage/emulated/0" to "/sdcard", "/storage/emulated/0" to "/storage/emulated/0"),
            granted,
        )
        assertTrue(StorageAccess.binds(hasAccess = false, externalDir = "/storage/emulated/0", dirExists = true).isEmpty())
        assertTrue(StorageAccess.binds(hasAccess = true, externalDir = "/storage/emulated/0", dirExists = false).isEmpty())
        assertTrue(StorageAccess.binds(hasAccess = true, externalDir = "  ", dirExists = true).isEmpty())
        assertTrue(StorageAccess.binds(hasAccess = true, externalDir = null, dirExists = true).isEmpty())
    }

    @Test
    fun prootArgsIncludeBindsWhenAccessGrantedAndStayCleanOtherwise() {
        val l = ProotLayout("/n", "/r", "/h", "/t", "/f", "/runhost")
        val with = StorageAccess.binds(true, "/storage/emulated/0", true)
        val a = ProotCommand.args(l, listOf("/bin/bash"), extraBinds = with)
        assertTrue(a.contains("/storage/emulated/0:/sdcard"))
        assertTrue(a.contains("/storage/emulated/0:/storage/emulated/0"))
        assertTrue(a.contains("--kill-on-exit"))
        assertTrue(a.contains("/runhost:/run"))

        val without = ProotCommand.args(l, listOf("/bin/bash"), extraBinds = StorageAccess.binds(false, "/storage/emulated/0", true))
        assertFalse(without.any { it.contains("/sdcard") })
        assertFalse(without.any { it.endsWith(":/storage/emulated/0") })
        assertEquals(ProotCommand.args(l, listOf("/bin/bash")), without)
    }

    @Test
    fun shouldWriteLinkDoesNotOverwriteRegularFiles() {
        assertTrue(StorageAccess.shouldWriteLink(exists = false, isSymlink = false, currentTarget = null, expectedTarget = "/sdcard"))
        assertTrue(StorageAccess.shouldWriteLink(exists = true, isSymlink = true, currentTarget = "/other", expectedTarget = "/sdcard"))
        assertFalse(StorageAccess.shouldWriteLink(exists = true, isSymlink = true, currentTarget = "/sdcard", expectedTarget = "/sdcard"))
        assertFalse(StorageAccess.shouldWriteLink(exists = true, isSymlink = true, currentTarget = "/sdcard/", expectedTarget = "/sdcard"))
        assertFalse(StorageAccess.shouldWriteLink(exists = true, isSymlink = false, currentTarget = null, expectedTarget = "/sdcard"))
    }

    @Test
    fun ensureHomeLinksCreatesExpectedSymlinks() {
        val root = Files.createTempDirectory("ocm-rootfs").toFile()
        val home = java.io.File(root, "root").apply { mkdirs() }
        val updated = StorageAccessHelper.ensureHomeLinks(root)
        assertTrue(updated.contains("sdcard"))
        assertTrue(updated.contains("storage/downloads"))
        val sdcard = java.io.File(home, "sdcard")
        assertTrue(Files.isSymbolicLink(sdcard.toPath()))
        assertEquals("/sdcard", Files.readSymbolicLink(sdcard.toPath()).toString())
        assertEquals("/sdcard/Download", Files.readSymbolicLink(java.io.File(home, "storage/downloads").toPath()).toString())
        assertEquals("/sdcard/Documents", Files.readSymbolicLink(java.io.File(home, "storage/documents").toPath()).toString())
        assertEquals("/sdcard/DCIM", Files.readSymbolicLink(java.io.File(home, "storage/dcim").toPath()).toString())
        assertEquals("/sdcard/Pictures", Files.readSymbolicLink(java.io.File(home, "storage/pictures").toPath()).toString())
        assertEquals("/sdcard/Movies", Files.readSymbolicLink(java.io.File(home, "storage/movies").toPath()).toString())
        assertEquals("/sdcard/Music", Files.readSymbolicLink(java.io.File(home, "storage/music").toPath()).toString())
        assertEquals("/sdcard", Files.readSymbolicLink(java.io.File(home, "storage/shared").toPath()).toString())
        val again = StorageAccessHelper.ensureHomeLinks(root)
        assertTrue(again.contains("sdcard"))
        // A regular file must be left alone.
        val clash = java.io.File(home, "storage/clashdir").apply { mkdirs() }
        java.io.File(clash, "keep").writeText("x")
        // Simulate a leftover regular file at a link path after we temporarily use a unique name: skip if exists and not a link.
        val pictures = java.io.File(home, "storage/pictures")
        Files.delete(pictures.toPath())
        pictures.writeText("not-a-link")
        val after = StorageAccessHelper.ensureHomeLinks(root)
        assertFalse(after.contains("storage/pictures"))
        assertTrue(pictures.isFile)
        assertEquals("not-a-link", pictures.readText())
        root.deleteRecursively()
    }

    @Test
    fun manageAllFilesIntentPrefersPackageSpecificAction() {
        val app = StorageAccess.manageAllFilesIntent("ru.dredd20.opencode", appSpecificResolves = true)
        assertEquals(StorageAccess.ManageFilesIntent.ACTION_APP, app.action)
        assertEquals("package:ru.dredd20.opencode", app.dataUri)
        val fallback = StorageAccess.manageAllFilesIntent("ru.dredd20.opencode", appSpecificResolves = false)
        assertEquals(StorageAccess.ManageFilesIntent.ACTION_ALL, fallback.action)
        assertNull(fallback.dataUri)
    }

    @Test
    fun restartAndBoundMarker() {
        assertTrue(StorageAccess.shouldRestartToMount(canBind = true, serverRunning = true, alreadyBound = false))
        assertFalse(StorageAccess.shouldRestartToMount(canBind = true, serverRunning = true, alreadyBound = true))
        assertFalse(StorageAccess.shouldRestartToMount(canBind = true, serverRunning = false, alreadyBound = false))
        assertFalse(StorageAccess.shouldRestartToMount(canBind = false, serverRunning = true, alreadyBound = false))
        assertTrue(StorageAccess.parseBoundMarker("1\n"))
        assertFalse(StorageAccess.parseBoundMarker("0\n"))
        assertFalse(StorageAccess.parseBoundMarker(null))
        assertEquals("1\n", StorageAccess.boundMarkerText(true))
        assertEquals("0\n", StorageAccess.boundMarkerText(false))
    }

    @Test
    fun statusJsonShape() {
        val data = StorageAccess.statusData(
            granted = true,
            externalPath = "/storage/emulated/0",
            mounted = true,
            dirExists = true,
            linksUpdated = true,
        )
        val j = PhoneResponse.wrap(data) as JSONObject
        assertTrue(j.getBoolean("granted"))
        assertTrue(j.getBoolean("mounted"))
        assertEquals("/storage/emulated/0", j.getString("externalPath"))
        val paths = j.getJSONObject("paths")
        assertEquals("/storage/emulated/0", paths.getString("/sdcard"))
        assertEquals("/storage/emulated/0", paths.getString("/storage/emulated/0"))
        assertEquals("/root/storage", paths.getString("~/storage"))
        assertEquals("/sdcard", j.getJSONObject("links").getString("storage/shared"))
        assertTrue(j.getBoolean("linksUpdated"))
        val denied = PhoneResponse.wrap(StorageAccess.statusData(false, null, false, false)) as JSONObject
        assertFalse(denied.getBoolean("granted"))
        assertTrue(denied.isNull("externalPath"))
        assertTrue(StorageAccess.deniedHintRu(true).contains("Выдать доступ"))
        assertTrue(StorageAccess.deniedHintEn(false).contains("Grant access"))
        assertTrue(StorageAccess.grantedLabelRu("/storage/emulated/0").startsWith("Разрешён: /sdcard"))
    }

    @Test
    fun phoneProtocolAcceptsStorageCommands() {
        assertTrue("storage-status" in PhoneProtocol.COMMANDS)
        assertTrue("setup-storage" in PhoneProtocol.COMMANDS)
        assertNull(PhoneProtocol.categoryFor("storage-status"))
        assertNull(PhoneProtocol.categoryFor("setup-storage"))
        val req = PhoneProtocol.parse("""{"v":1,"id":"s1","token":"t","cmd":"storage-status","args":{}}""")
        assertEquals("s1", req!!.id)
        assertEquals("storage-status", req.cmd)
        val setup = PhoneProtocol.parse("""{"v":1,"id":"s2","token":"t","cmd":"setup-storage","args":{}}""")
        assertEquals("setup-storage", setup!!.cmd)
        val resp = PhoneResponse.ok("s1", StorageAccess.statusData(false, null, false, false)).toJson()
        assertFalse(resp.getJSONObject("data").getBoolean("granted"))
        val unknown = PhoneRequest("1", "t", "not-a-command", JSONObject())
        assertFalse(unknown.cmd in PhoneProtocol.COMMANDS)
        assertFalse("storage-status" in PhoneProtocol.DANGEROUS)
        assertFalse("setup-storage" in PhoneProtocol.DANGEROUS)
    }

    @Test
    fun homeLinkTableMatchesTermuxLayout() {
        val map = StorageAccess.HOME_LINKS.toMap()
        assertEquals(8, map.size)
        assertEquals("/sdcard", map["sdcard"])
        assertEquals("/sdcard", map["storage/shared"])
        assertEquals("/sdcard/Download", map["storage/downloads"])
        assertEquals("/sdcard/Documents", map["storage/documents"])
        assertEquals("/sdcard/DCIM", map["storage/dcim"])
        assertEquals("/sdcard/Pictures", map["storage/pictures"])
        assertEquals("/sdcard/Movies", map["storage/movies"])
        assertEquals("/sdcard/Music", map["storage/music"])
    }
}
