package com.soloit.doubleentry.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.soloit.doubleentry.desktop.ui.DesktopTheme
import com.soloit.doubleentry.desktop.ui.LocalApp
import com.soloit.doubleentry.desktop.ui.settings.EmailSignIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** Signing in with a password: it stays hidden, and Enter submits it. The sign-in itself is faked, so nothing is sent. */
@OptIn(ExperimentalTestApi::class)
class EmailSignInTest {
    private val desktop = TestDesktop()

    @After
    fun tearDown() = desktop.close()

    @Test
    fun signingInWithTheKeyboard() = signIn(fontScale = 1f)

    @Test
    fun signingInAtTheLargestFontSize() = signIn(fontScale = 2f)

    private fun signIn(fontScale: Float) = runDesktopComposeUiTest(500, 500) {
        val sent = mutableListOf<Pair<String, String>>()
        setContent {
            CompositionLocalProvider(LocalApp provides desktop.state, LocalDensity provides Density(1f, fontScale)) {
                DesktopTheme(dark = false) {
                    EmailSignIn(onQuestion = {}, email = "anna@example.com", signIn = { email, password ->
                        sent += email to password
                        null
                    })
                }
            }
        }

        val password = onNode(hasSetTextAction() and !hasText("anna@example.com"))
        password.performTextInput("correct horse")
        waitForIdle()
        onNodeWithText("Sign in").assertIsDisplayed()
        val screenshots = File("build/screenshots").apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(screenshots, "email-sign-in-${fontScale}x.png"))

        val semantics = password.fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Password in semantics)
        // What is drawn: one bullet per character, the last one included.
        val drawn = mutableListOf<TextLayoutResult>()
        assertTrue(semantics[SemanticsActions.GetTextLayoutResult].action!!(drawn))
        assertEquals("•".repeat("correct horse".length), drawn.single().layoutInput.text.text)

        password.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { sent.isNotEmpty() }
        assertEquals(listOf("anna@example.com" to "correct horse"), sent)
    }
}
