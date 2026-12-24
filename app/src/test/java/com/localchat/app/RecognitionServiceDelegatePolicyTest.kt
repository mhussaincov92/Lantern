package com.localchat.app

import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecognitionServiceDelegatePolicyTest {
    private val own = ComponentName("com.localchat.app", "com.localchat.app.LocalRecognitionService")
    private val systemA = ComponentName("com.example.speech", "com.example.speech.RecognitionService")
    private val systemB = ComponentName("com.example.other", "com.example.other.Recognizer")

    @Test
    fun prefersConfiguredExternalRecognizerWhenAvailable() {
        assertEquals(
            systemB,
            RecognitionServiceDelegatePolicy.choose(
                ownPackageName = "com.localchat.app",
                preferred = systemB,
                candidates = listOf(own, systemA, systemB)
            )
        )
    }

    @Test
    fun skipsLanternBridgeAndFallsBackToAnExternalCandidate() {
        assertEquals(
            systemA,
            RecognitionServiceDelegatePolicy.choose(
                ownPackageName = "com.localchat.app",
                preferred = own,
                candidates = listOf(own, systemA)
            )
        )
    }

    @Test
    fun returnsNullWhenNoExternalRecognizerIsInstalled() {
        assertNull(
            RecognitionServiceDelegatePolicy.choose(
                ownPackageName = "com.localchat.app",
                preferred = own,
                candidates = listOf(own)
            )
        )
    }


    @Test
    fun unprotectedExportedExternalRecognizerCanBeUsedByTheBridge() {
        assertEquals(
            true,
            RecognitionServiceDelegatePolicy.isBindableExternalRecognizer(
                ownPackageName = "com.localchat.app",
                candidatePackageName = "com.example.speech",
                exported = true,
                canHoldRequiredPermission = true
            )
        )
    }

    @Test
    fun recognizerProtectedByPermissionLanternCannotHoldIsRejected() {
        assertEquals(
            false,
            RecognitionServiceDelegatePolicy.isBindableExternalRecognizer(
                ownPackageName = "com.localchat.app",
                candidatePackageName = "com.example.speech",
                exported = true,
                canHoldRequiredPermission = false
            )
        )
    }

    @Test
    fun unexportedAndSelfHostedRecognizersAreRejected() {
        assertEquals(
            false,
            RecognitionServiceDelegatePolicy.isBindableExternalRecognizer(
                ownPackageName = "com.localchat.app",
                candidatePackageName = "com.example.speech",
                exported = false,
                canHoldRequiredPermission = true
            )
        )
        assertEquals(
            false,
            RecognitionServiceDelegatePolicy.isBindableExternalRecognizer(
                ownPackageName = "com.localchat.app",
                candidatePackageName = "com.localchat.app",
                exported = true,
                canHoldRequiredPermission = true
            )
        )
    }
}
