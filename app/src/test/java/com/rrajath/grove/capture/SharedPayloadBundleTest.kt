package com.rrajath.grove.capture

import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.testing.TestGroveApplication

/**
 * [SharedPayload] travels as an intent extra and in saved state: it must come
 * back unchanged after a real parcel round trip, as across process death.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class SharedPayloadBundleTest {

    private fun parcelRoundTrip(bundle: Bundle): Bundle {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            return parcel.readBundle(javaClass.classLoader)!!
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `payload survives a parcelled bundle`() {
        val payload = SharedPayload(
            text = "Article Title: a note", url = "https://example.com/a?b=1", subject = "Article Title", body = "a note",
        )
        val outer = Bundle().apply { putBundle(SharedPayload.EXTRA, payload.toBundle()) }

        val restored = SharedPayload.fromBundle(parcelRoundTrip(outer).getBundle(SharedPayload.EXTRA))

        assertEquals(payload, restored)
    }

    @Test
    fun `text-only and url-only payloads keep their empty half`() {
        listOf(SharedPayload(text = "just text"), SharedPayload(url = "https://x.example")).forEach {
            assertEquals(it, SharedPayload.fromBundle(parcelRoundTrip(it.toBundle())))
        }
    }

    @Test
    fun `the bundle holds the shared text once`() {
        // body is the tail of text; a second copy of it doubled a long share's saved state.
        val article = "A paragraph of a long article.\n".repeat(2_000)
        val payload = SharedPayload.from(subject = "Title", sharedText = "$article https://example.com/a")

        val bundle = payload.toBundle()

        assertEquals(payload.text.length + payload.url.length + payload.subject.length, bundle.keySet().sumOf {
            @Suppress("DEPRECATION")
            (bundle.get(it) as? String)?.length ?: 0
        })
        assertEquals(payload, SharedPayload.fromBundle(parcelRoundTrip(bundle)))
    }

    @Test
    fun `a body that is not the tail of text still round-trips`() {
        val payload = SharedPayload(text = "Title: one", url = "https://x.example", subject = "Title", body = "other")
        assertEquals(payload, SharedPayload.fromBundle(parcelRoundTrip(payload.toBundle())))
    }

    @Test
    fun `a missing bundle is no payload`() {
        assertNull(SharedPayload.fromBundle(null))
    }

    @Test
    fun `send intent is parsed and carried as the extra`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Title")
            putExtra(Intent.EXTRA_TEXT, "https://example.com/a")
        }
        val payload = SharedPayload.fromSendIntent(intent)!!
        intent.putExtra(SharedPayload.EXTRA, payload.toBundle())

        assertEquals(SharedPayload(text = "Title", url = "https://example.com/a", subject = "Title"), payload)
        assertEquals(payload, SharedPayload.fromBundle(intent.getBundleExtra(SharedPayload.EXTRA)))
    }

    @Test
    fun `non-text, non-send and empty intents carry no payload`() {
        assertNull(SharedPayload.fromSendIntent(Intent(Intent.ACTION_VIEW).apply { type = "text/plain" }))
        assertNull(SharedPayload.fromSendIntent(Intent(Intent.ACTION_SEND).apply { type = "image/png" }))
        assertNull(SharedPayload.fromSendIntent(Intent(Intent.ACTION_SEND).apply { type = "text/plain" }))
        assertNull(SharedPayload.fromSendIntent(null))
    }
}
