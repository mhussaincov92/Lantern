package com.localchat.app

/** Whether asynchronous CameraX callbacks may still interact with the Activity UI. */
internal fun shouldContinueCameraActivityWork(
    isFinishing: Boolean,
    isDestroyed: Boolean
): Boolean = !isFinishing && !isDestroyed
