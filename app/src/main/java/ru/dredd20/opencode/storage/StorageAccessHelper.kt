package ru.dredd20.opencode.storage

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject
import ru.dredd20.opencode.i18n.tr
import ru.dredd20.opencode.phone.PhoneResponse
import ru.dredd20.opencode.runtime.EmbeddedRuntime
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

object StorageAccessHelper {
    fun hasStorageAccess(context: Context): Boolean {
        val sdk = Build.VERSION.SDK_INT
        return if (StorageAccess.usesAllFilesAccess(sdk)) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            val write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            StorageAccess.hasAccess(sdk, isExternalStorageManager = false, readGranted = read, writeGranted = write)
        }
    }

    fun externalPath(): String = Environment.getExternalStorageDirectory().absolutePath

    fun externalDir(): File = File(externalPath())

    fun dirExists(): Boolean = externalDir().isDirectory

    fun canBind(context: Context): Boolean =
        hasStorageAccess(context) && dirExists() && externalPath().isNotBlank()

    fun prootBinds(context: Context): List<Pair<String, String>> =
        StorageAccess.binds(hasStorageAccess(context), externalPath(), dirExists())

    fun runtimePermissions(): Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    fun manageAllFilesIntent(context: Context): Intent {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).setData(pkgUri)
        val resolves = app.resolveActivity(context.packageManager) != null
        val spec = StorageAccess.manageAllFilesIntent(context.packageName, resolves)
        return Intent(spec.action).also { i ->
            if (spec.dataUri != null) i.data = Uri.parse(spec.dataUri)
        }
    }

    fun grantAccessIntent(context: Context): Intent? =
        if (StorageAccess.usesAllFilesAccess(Build.VERSION.SDK_INT)) manageAllFilesIntent(context) else null

    fun boundMarkerFile(context: Context): File =
        File(EmbeddedRuntime.hostDir(context), StorageAccess.BOUND_MARKER_NAME)

    fun writeBound(context: Context, bound: Boolean) {
        val f = boundMarkerFile(context)
        f.parentFile?.mkdirs()
        f.writeText(StorageAccess.boundMarkerText(bound))
    }

    fun isCurrentServerBound(context: Context): Boolean =
        StorageAccess.parseBoundMarker(runCatching { boundMarkerFile(context).readText() }.getOrNull())

    fun shouldRestartToMount(context: Context, serverRunning: Boolean): Boolean =
        StorageAccess.shouldRestartToMount(canBind(context), serverRunning, isCurrentServerBound(context))

    /** Create or refresh ~/sdcard and ~/storage links inside the guest rootfs (host-side paths). */
    fun ensureHomeLinks(rootfs: File): List<String> {
        val home = File(rootfs, "root")
        if (!home.isDirectory) return emptyList()
        File(home, "storage").mkdirs()
        val updated = mutableListOf<String>()
        for ((rel, target) in StorageAccess.HOME_LINKS) {
            val link = File(home, rel)
            link.parentFile?.mkdirs()
            val path = link.toPath()
            val exists = Files.exists(path) || Files.isSymbolicLink(path)
            val isLink = Files.isSymbolicLink(path)
            val current = if (isLink) runCatching { Files.readSymbolicLink(path).toString() }.getOrNull() else null
            if (!StorageAccess.shouldWriteLink(exists, isLink, current, target)) {
                if (isLink) updated += rel
                continue
            }
            if (isLink) runCatching { Files.delete(path) }
            runCatching {
                Files.createSymbolicLink(path, Paths.get(target))
                updated += rel
            }
        }
        return updated
    }

    fun status(
        context: Context,
        mounted: Boolean = isCurrentServerBound(context),
        setup: Boolean = false,
    ): JSONObject {
        val granted = hasStorageAccess(context)
        val path = externalPath()
        val exists = dirExists()
        var linksUpdated = false
        if (setup && granted) {
            val root = EmbeddedRuntime.rootfsDir(context)
            if (root.isDirectory) {
                linksUpdated = ensureHomeLinks(root).isNotEmpty()
            }
        }
        val data = StorageAccess.statusData(granted, path, mounted, exists, linksUpdated)
        val j = PhoneResponse.wrap(data) as JSONObject
        if (granted) {
            j.put("message", tr(StorageAccess.grantedLabelRu(path), StorageAccess.grantedLabelEn(path)))
            if (setup) {
                val extra = tr(
                    if (linksUpdated) "Симлинки ~/sdcard и ~/storage обновлены." else "Симлинки ~/sdcard и ~/storage уже на месте.",
                    if (linksUpdated) "Symlinks ~/sdcard and ~/storage were updated." else "Symlinks ~/sdcard and ~/storage are already in place.",
                )
                j.put("message", j.getString("message") + " " + extra)
            }
        } else {
            val usesAll = StorageAccess.usesAllFilesAccess(Build.VERSION.SDK_INT)
            val hint = tr(StorageAccess.deniedHintRu(usesAll), StorageAccess.deniedHintEn(usesAll))
            j.put("hint", hint)
            j.put("message", hint)
        }
        return j
    }
}
