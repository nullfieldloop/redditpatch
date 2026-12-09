/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ShareLinkSanitizerTest {
    @Test
    public void stripsTrackingParamsAndPreservesNonTrackingParams() {
        String input = "https://www.reddit.com/r/android/comments/abc123/test/?utm_source=share&utm_medium=android_app&share_id=xyz&context=3#top";
        String expected = "https://www.reddit.com/r/android/comments/abc123/test/?context=3#top";
        assertEquals(expected, ShareLinkSanitizer.sanitizeUrl(input));
    }

    @Test
    public void stripsAllTrackingParamsCleanly() {
        String input = "https://www.reddit.com/r/android/comments/abc123/test/?share_id=xyz&ref=share&rdt=12345";
        String expected = "https://www.reddit.com/r/android/comments/abc123/test/";
        assertEquals(expected, ShareLinkSanitizer.sanitizeUrl(input));
    }

    @Test
    public void handlesNullAndPlainUrls() {
        assertNull(ShareLinkSanitizer.sanitizeUrl(null));
        assertEquals("https://www.reddit.com/r/android", ShareLinkSanitizer.sanitizeUrl("https://www.reddit.com/r/android"));
    }
}
