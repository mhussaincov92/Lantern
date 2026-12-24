package com.localchat.app

import java.io.File

/** Resolves only UUID-named camera captures directly inside the app cache directory. */
internal object CameraTempPhotoPolicy {
    private val managedName = Regex(
        "^quick_photo_[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.jpg$"
    )

    fun resolveManagedFile(cacheDirectory: File, candidate: File): File? {
        val root = runCatching { cacheDirectory.canonicalFile }.getOrNull() ?: return null
        val resolved = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (resolved.parentFile != root || !managedName.matches(resolved.name)) return null
        return resolved
    }
}
