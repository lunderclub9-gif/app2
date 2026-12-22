package com.example

import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
  @Test
  fun useAppContext() {
    val appContext = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
  }
}

@RunWith(AndroidJUnit4::class)
class MainActivityScreenshotTest {
  @get:Rule
  val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun freshInstallShowsRegistrationScreenAndSavesRealScreenshot() {
    // A clean emulator has no local accounts, so the first screen must offer workspace creation.
    composeTestRule.waitUntil(timeoutMillis = 20_000) {
      composeTestRule.onAllNodesWithText("Créer un espace").fetchSemanticsNodes().isNotEmpty()
    }

    composeTestRule.onNodeWithText("REVÊTEMENT").assertExists()
    composeTestRule.onNodeWithText("Créer un espace").assertIsDisplayed()

    val bitmap = composeTestRule.onRoot().captureToImage().asAndroidBitmap()
    assertTrue("Rendered UI screenshot must have a real size", bitmap.width > 0 && bitmap.height > 0)

    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val picturesDirectory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
    assertNotNull("App-specific external pictures directory is unavailable", picturesDirectory)
    val screenshotDirectory = File(picturesDirectory, "ui-screenshots")
    assertTrue(
      "Could not create the Android UI screenshot directory",
      screenshotDirectory.mkdirs() || screenshotDirectory.isDirectory
    )

    val screenshot = File(screenshotDirectory, "auth-screen.png")
    FileOutputStream(screenshot).use { output ->
      assertTrue("Could not encode the Android UI screenshot", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
    }
    assertTrue("Android UI screenshot file is empty", screenshot.isFile && screenshot.length() > 0)
  }
}
