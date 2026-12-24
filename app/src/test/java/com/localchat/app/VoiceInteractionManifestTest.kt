package com.localchat.app

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSessionService
import android.util.Xml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceInteractionManifestTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val packageManager get() = context.packageManager

    @Test
    fun bothVoiceServicesAreExportedButRequireSystemVoiceBindingPermission() {
        val voiceService = packageManager.getServiceInfo(
            ComponentName(context, LocalVoiceInteractionService::class.java),
            PackageManager.GET_META_DATA
        )
        val sessionService = packageManager.getServiceInfo(
            ComponentName(context, LocalVoiceInteractionSessionService::class.java),
            PackageManager.GET_META_DATA
        )

        assertTrue(voiceService.exported)
        assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, voiceService.permission)
        assertTrue(sessionService.exported)
        assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, sessionService.permission)
    }

    @Test
    fun voiceServiceMetadataKeepsAssistantEligibilityAndPointsToLanternSession() {
        val voiceService = packageManager.getServiceInfo(
            ComponentName(context, LocalVoiceInteractionService::class.java),
            PackageManager.GET_META_DATA
        )
        val metadata = requireNotNull(voiceService.metaData)
        val xmlResource = metadata.getInt(VoiceInteractionService.SERVICE_META_DATA)
        assertTrue(xmlResource != 0)

        val parser = context.resources.getXml(xmlResource)
        try {
            var foundRoot = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG &&
                    parser.name == "voice-interaction-service"
                ) {
                    val namespace = "http://schemas.android.com/apk/res/android"
                    assertEquals(
                        LocalVoiceInteractionSessionService::class.java.name,
                        parser.getAttributeValue(namespace, "sessionService")
                    )
                    assertEquals(
                        LocalRecognitionService::class.java.name,
                        parser.getAttributeValue(namespace, "recognitionService")
                    )
                    assertEquals("true", parser.getAttributeValue(namespace, "supportsAssist"))
                    foundRoot = true
                    break
                }
            }
            assertTrue(foundRoot)
        } finally {
            parser.close()
        }
    }

    @Test
    fun legacyRecognitionBridgeIsProtectedAndNotSelectableAsTheDeviceDefault() {
        val recognitionService = packageManager.getServiceInfo(
            ComponentName(context, LocalRecognitionService::class.java),
            PackageManager.GET_META_DATA
        )
        assertTrue(recognitionService.exported)
        assertEquals(
            "android.permission.BIND_SPEECH_RECOGNITION",
            recognitionService.permission
        )

        val metadata = requireNotNull(recognitionService.metaData)
        val xmlResource = metadata.getInt(android.speech.RecognitionService.SERVICE_META_DATA)
        assertTrue(xmlResource != 0)
        val parser = context.resources.getXml(xmlResource)
        try {
            var foundRoot = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG &&
                    parser.name == "recognition-service"
                ) {
                    val namespace = "http://schemas.android.com/apk/res/android"
                    assertEquals("false", parser.getAttributeValue(namespace, "selectableAsDefault"))
                    foundRoot = true
                    break
                }
            }
            assertTrue(foundRoot)
        } finally {
            parser.close()
        }
    }

    @Test
    fun platformIntentActionsResolveToTheExpectedLanternServices() {
        val voiceServices = packageManager.queryIntentServices(
            android.content.Intent(VoiceInteractionService.SERVICE_INTERFACE),
            0
        )
        val sessionServices = packageManager.queryIntentServices(
            android.content.Intent("android.service.voice.VoiceInteractionSessionService"),
            0
        )
        val recognitionServices = packageManager.queryIntentServices(
            android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE),
            0
        )

        assertTrue(voiceServices.any { it.serviceInfo.name == LocalVoiceInteractionService::class.java.name })
        assertTrue(sessionServices.any { it.serviceInfo.name == LocalVoiceInteractionSessionService::class.java.name })
        assertTrue(recognitionServices.any { it.serviceInfo.name == LocalRecognitionService::class.java.name })
    }
}
