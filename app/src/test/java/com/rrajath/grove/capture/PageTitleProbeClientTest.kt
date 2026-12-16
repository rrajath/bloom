package com.rrajath.grove.capture

import android.net.Uri
import android.webkit.WebResourceRequest
import com.rrajath.grove.capture.PageTitleFetcher.ProbeStep
import com.rrajath.grove.capture.PageTitleFetcher.TitleProbeClient
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * RR-314: sharing an Instagram link saved it as "Webpage not available". Instagram serves the
 * brand-only title "Instagram" over plain HTTP, so the fetch falls back to the hidden WebView;
 * when that WebView's main frame fails to load it shows Chromium's error page, and its title
 * was accepted as the page's real title. These drive the same client the WebView fallback uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class PageTitleProbeClientTest {

    private val instagramUrl = "https://www.instagram.com/reel/DAxyz123ABC/"

    private var errorsReported = 0
    private var pagesFinished = 0
    private val client = TitleProbeClient(
        onPageFinished = { pagesFinished++ },
        onMainFrameError = { errorsReported++ },
    )

    private fun request(url: String, mainFrame: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Test
    fun `error page title is not accepted after the main frame fails`() {
        client.onReceivedError(null, request(instagramUrl, mainFrame = true), null)

        assertEquals(1, errorsReported)
        assertEquals(ProbeStep.Done(null), client.probe("Webpage not available", instagramUrl))
    }

    @Test
    fun `a failed subresource does not end the probe`() {
        client.onReceivedError(null, request("https://cdn.example.com/x.js", mainFrame = false), null)

        assertEquals(0, errorsReported)
        assertEquals(ProbeStep.Done("Cat video on Instagram"), client.probe("Cat video on Instagram", instagramUrl))
    }

    @Test
    fun `brand shell title keeps polling until the real title arrives`() {
        assertEquals(ProbeStep.KeepPolling, client.probe("Instagram", instagramUrl))
        assertEquals(ProbeStep.Done("Cat video on Instagram"), client.probe("Cat video on Instagram", instagramUrl))
    }

    @Test
    fun `app hand-off schemes are blocked, web navigations are not`() {
        assertTrue(client.shouldOverrideUrlLoading(null, request("intent://reel/DAxyz#Intent;scheme=instagram;end", true)))
        assertTrue(client.shouldOverrideUrlLoading(null, request("instagram://reel?id=1", true)))
        assertFalse(client.shouldOverrideUrlLoading(null, request("https://www.instagram.com/accounts/login/", true)))
        assertFalse(client.shouldOverrideUrlLoading(null, request("http://example.com/", true)))
    }

    @Test
    fun `page finished after a main frame error does not restart polling`() {
        client.onReceivedError(null, request(instagramUrl, mainFrame = true), null)
        client.onPageFinished(null, instagramUrl)

        assertEquals(0, pagesFinished)
    }
}
