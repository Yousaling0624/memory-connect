package com.memory.connect

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.sdk.MemoryContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConsentActivityManifestTest {
    @Test
    fun consentActivityResolvesFromSdkIntentAndActionFilter() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = context.packageManager

        val actionIntent = Intent(MemoryContract.ACTION_REQUEST_ACCESS)
            .setPackage(context.packageName)
        val actionResolution = packageManager.resolveActivity(
            actionIntent,
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        assertNotNull("Package-scoped REQUEST_ACCESS intent must resolve", actionResolution)
        assertEquals(MemoryContract.CONSENT_ACTIVITY, actionResolution!!.activityInfo.name)
        assertTrue(actionResolution.activityInfo.exported)

        val directIntent = Intent().setClassName(
            MemoryContract.APP_PACKAGE,
            MemoryContract.CONSENT_ACTIVITY,
        )
        val directResolution = packageManager.resolveActivity(directIntent, 0)
        assertNotNull("SDK explicit-component intent must resolve", directResolution)
        assertEquals(MemoryContract.CONSENT_ACTIVITY, directResolution!!.activityInfo.name)
    }
}
