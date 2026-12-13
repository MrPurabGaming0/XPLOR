package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExampleRobolectricTest {

    @Test
    fun `app name and container initialize cleanly on Android 13`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("XPLOR", context.getString(R.string.app_name))
        val container = XplorContainer(context)
        assertTrue(container.adbEngine.status.value.androidVersion.contains("Android"))
    }
}
