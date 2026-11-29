package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Mobile OBS Studio", appName)
  }

  @Test
  fun `stream key vault encrypts and decrypts cleanly`() {
    val raw = "rtmp_secret_stream_key_8842"
    val encrypted = com.example.mobileobs.security.StreamKeyVault.encrypt(raw)
    assertEquals(true, encrypted.startsWith("enc_v1:"))
    assertEquals(false, encrypted.contains(raw))
    assertEquals(raw, com.example.mobileobs.security.StreamKeyVault.decrypt(encrypted))
  }
}
