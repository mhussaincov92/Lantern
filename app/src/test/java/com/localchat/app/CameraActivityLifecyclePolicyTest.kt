package com.localchat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraActivityLifecyclePolicyTest {
    @Test
    fun allowsCallbacksWhileActivityIsActive() {
        assertTrue(
            shouldContinueCameraActivityWork(
                isFinishing = false,
                isDestroyed = false
            )
        )
    }

    @Test
    fun rejectsCallbacksWhileActivityIsFinishing() {
        assertFalse(
            shouldContinueCameraActivityWork(
                isFinishing = true,
                isDestroyed = false
            )
        )
    }

    @Test
    fun rejectsCallbacksAfterActivityIsDestroyed() {
        assertFalse(
            shouldContinueCameraActivityWork(
                isFinishing = false,
                isDestroyed = true
            )
        )
    }

    @Test
    fun rejectsCallbacksWhenActivityIsBothFinishingAndDestroyed() {
        assertFalse(
            shouldContinueCameraActivityWork(
                isFinishing = true,
                isDestroyed = true
            )
        )
    }
}
