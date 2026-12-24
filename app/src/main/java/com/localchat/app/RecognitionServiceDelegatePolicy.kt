package com.localchat.app

import android.content.ComponentName

/** Chooses a configured external recognizer and never returns Lantern's own bridge. */
internal object RecognitionServiceDelegatePolicy {
    fun isBindableExternalRecognizer(
        ownPackageName: String,
        candidatePackageName: String,
        exported: Boolean,
        canHoldRequiredPermission: Boolean
    ): Boolean =
        exported &&
            candidatePackageName != ownPackageName &&
            canHoldRequiredPermission

    fun choose(
        ownPackageName: String,
        preferred: ComponentName?,
        candidates: List<ComponentName>
    ): ComponentName? {
        val external = candidates.distinct().filter { it.packageName != ownPackageName }
        return preferred?.takeIf { it in external } ?: external.firstOrNull()
    }
}
