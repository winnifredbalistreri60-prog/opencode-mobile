package ru.dredd20.opencode.storage

/**
 * Pure storage-access helpers. No Android types, so unit tests can run on the JVM.
 */
object StorageAccess {
    const val GUEST_SDCARD = "/sdcard"
    const val GUEST_EMULATED = "/storage/emulated/0"
    const val GUEST_HOME_STORAGE = "/root/storage"
    const val GUEST_HOME_SDCARD = "/root/sdcard"
    const val BOUND_MARKER_NAME = "storage-bound"
    const val SDK_MANAGE_EXTERNAL = 30

    /** Relative to guest $HOME (/root). Targets are guest paths after the /sdcard bind. */
    val HOME_LINKS: List<Pair<String, String>> = listOf(
        "sdcard" to GUEST_SDCARD,
        "storage/shared" to GUEST_SDCARD,
        "storage/downloads" to "$GUEST_SDCARD/Download",
        "storage/documents" to "$GUEST_SDCARD/Documents",
        "storage/dcim" to "$GUEST_SDCARD/DCIM",
        "storage/pictures" to "$GUEST_SDCARD/Pictures",
        "storage/movies" to "$GUEST_SDCARD/Movies",
        "storage/music" to "$GUEST_SDCARD/Music",
    )

    fun hasAccess(
        sdkInt: Int,
        isExternalStorageManager: Boolean,
        readGranted: Boolean,
        writeGranted: Boolean,
    ): Boolean = if (sdkInt >= SDK_MANAGE_EXTERNAL) {
        isExternalStorageManager
    } else {
        readGranted && writeGranted
    }

    fun usesAllFilesAccess(sdkInt: Int): Boolean = sdkInt >= SDK_MANAGE_EXTERNAL

    /**
     * Bind mounts for proot. Empty when there is no access or the host directory is missing,
     * so proot still starts without the permission.
     */
    fun binds(hasAccess: Boolean, externalDir: String?, dirExists: Boolean): List<Pair<String, String>> {
        if (!hasAccess || !dirExists) return emptyList()
        val dir = externalDir?.trim().orEmpty()
        if (dir.isEmpty()) return emptyList()
        return listOf(dir to GUEST_SDCARD, dir to GUEST_EMULATED)
    }

    /** Replace a symlink if missing or pointing elsewhere; never overwrite a regular file or directory. */
    fun shouldWriteLink(exists: Boolean, isSymlink: Boolean, currentTarget: String?, expectedTarget: String): Boolean {
        if (!exists) return true
        if (!isSymlink) return false
        return normalizeLinkTarget(currentTarget) != normalizeLinkTarget(expectedTarget)
    }

    fun normalizeLinkTarget(raw: String?): String = raw?.trim().orEmpty().trimEnd('/')

    data class ManageFilesIntent(
        val action: String,
        val dataUri: String?,
    ) {
        companion object {
            const val ACTION_APP = "android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION"
            const val ACTION_ALL = "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION"
        }
    }

    fun manageAllFilesIntent(packageName: String, appSpecificResolves: Boolean): ManageFilesIntent {
        val uri = "package:$packageName"
        return if (appSpecificResolves) {
            ManageFilesIntent(ManageFilesIntent.ACTION_APP, uri)
        } else {
            ManageFilesIntent(ManageFilesIntent.ACTION_ALL, null)
        }
    }

    fun shouldRestartToMount(
        canBind: Boolean,
        serverRunning: Boolean,
        alreadyBound: Boolean,
    ): Boolean = canBind && serverRunning && !alreadyBound

    fun parseBoundMarker(text: String?): Boolean = text?.trim() == "1"

    fun boundMarkerText(bound: Boolean): String = if (bound) "1\n" else "0\n"

    /**
     * JSON-ready status payload (hint/message are added by the helper so they can be translated).
     */
    fun statusData(
        granted: Boolean,
        externalPath: String?,
        mounted: Boolean,
        dirExists: Boolean,
        linksUpdated: Boolean = false,
    ): Map<String, Any?> {
        val path = externalPath?.trim()?.takeIf { it.isNotEmpty() }
        val paths = linkedMapOf(
            GUEST_SDCARD to (path ?: GUEST_SDCARD),
            GUEST_EMULATED to (path ?: GUEST_EMULATED),
            "~/storage" to GUEST_HOME_STORAGE,
            "~/sdcard" to GUEST_SDCARD,
        )
        val links = HOME_LINKS.associate { it.first to it.second }
        return linkedMapOf(
            "granted" to granted,
            "externalPath" to path,
            "mounted" to mounted,
            "dirExists" to dirExists,
            "paths" to paths,
            "links" to links,
            "linksUpdated" to linksUpdated,
        )
    }

    fun deniedHintRu(usesAllFiles: Boolean): String = if (usesAllFiles) {
        "Нет доступа ко всем файлам. Откройте Настройки приложения → Доступ к файлам телефона → Выдать доступ и разрешите доступ ко всем файлам."
    } else {
        "Нет доступа к памяти. Откройте Настройки приложения → Доступ к файлам телефона → Выдать доступ и подтвердите разрешения."
    }

    fun deniedHintEn(usesAllFiles: Boolean): String = if (usesAllFiles) {
        "All-files access is not granted. Open App settings → Phone storage access → Grant access, then allow access to all files."
    } else {
        "Storage access is not granted. Open App settings → Phone storage access → Grant access and confirm the permissions."
    }

    fun grantedLabelRu(externalPath: String?): String {
        val path = externalPath?.trim()?.takeIf { it.isNotEmpty() } ?: GUEST_SDCARD
        return "Разрешён: $GUEST_SDCARD ($path)"
    }

    fun grantedLabelEn(externalPath: String?): String {
        val path = externalPath?.trim()?.takeIf { it.isNotEmpty() } ?: GUEST_SDCARD
        return "Granted: $GUEST_SDCARD ($path)"
    }
}
