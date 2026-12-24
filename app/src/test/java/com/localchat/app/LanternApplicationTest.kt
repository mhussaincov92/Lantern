package com.localchat.app

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LanternApplicationTest {
    @Test
    fun foregroundServiceCanCancelTheApplicationOwnedStreamingCall() {
        val application = RuntimeEnvironment.getApplication() as LanternApplication
        val call = OkHttpClient().newCall(
            Request.Builder().url("http://127.0.0.1:1/v1/chat/completions").build()
        )

        application.setActiveStreamingCall(call)
        application.cancelActiveStreamingCall()

        assertTrue("the application-owned call must be cancelled", call.isCanceled())
    }

    @Test
    fun cancellingWhenNoStreamingCallIsActiveIsSafe() {
        val application = RuntimeEnvironment.getApplication() as LanternApplication

        application.cancelActiveStreamingCall()
        application.cancelActiveStreamingCall()
    }
}
