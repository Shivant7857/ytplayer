package org.schabi.newpipe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.util.YouTubeShortsEngine

class FeatureVerificationTest {

    @Test
    fun shortsFilterDetectsShortsUrlsAndShortDurations() {
        val shortUrlItem = StreamInfoItem(0, "https://www.youtube.com/shorts/abc123", "Clip", StreamType.VIDEO_STREAM)
        shortUrlItem.duration = -1
        assertTrue(YouTubeShortsEngine.isShortItem(shortUrlItem))

        val shortDurationItem = StreamInfoItem(0, "https://www.youtube.com/watch?v=abc123", "Quick", StreamType.VIDEO_STREAM)
        shortDurationItem.duration = 45
        assertTrue(YouTubeShortsEngine.isShortItem(shortDurationItem))

        val longVideoItem = StreamInfoItem(0, "https://www.youtube.com/watch?v=long999", "Documentary", StreamType.VIDEO_STREAM)
        longVideoItem.duration = 620
        assertFalse(YouTubeShortsEngine.isShortItem(longVideoItem))

        val liveItem = StreamInfoItem(0, "https://www.youtube.com/watch?v=live123", "Live", StreamType.LIVE_STREAM)
        liveItem.duration = 30
        assertFalse(YouTubeShortsEngine.isShortItem(liveItem))
    }
}
