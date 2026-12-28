package com.localchat.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LanternDevInstallIdentityTest {
    @Test
    fun debugBuildUsesDedicatedPackageAndAccessibleLauncherName() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = targetContext.packageManager

        assertEquals("com.localchat.app.dev", targetContext.packageName)
        assertEquals(
            "Lantern Dev",
            targetContext.applicationInfo.loadLabel(packageManager).toString()
        )
        assertNotNull(
            "Lantern Dev must retain a launcher entry under its separate package name.",
            packageManager.getLaunchIntentForPackage(targetContext.packageName)
        )
    }
}
