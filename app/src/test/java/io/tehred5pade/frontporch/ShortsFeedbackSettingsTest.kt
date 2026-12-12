package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.prefs.parseShortFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsFeedbackSettingsTest {

    @Test
    fun twoDislikesWithoutLikeBlockChannel() {
        val feedback = parseShortFeedback(
            setOf(
                "bad1|UCBAD|D",
                "bad2|UCBAD|D",
                "goodElsewhere|UCGROUP|L"
            )
        )

        assertEquals(2, feedback.dislikedChannelCounts["UCBAD"])
        assertTrue(feedback.blockedChannelIds.contains("UCBAD"))
        assertFalse(feedback.blockedChannelIds.contains("UCGROUP"))
    }

    @Test
    fun likeKeepsChannelUnblockedAfterTwoDislikes() {
        val feedback = parseShortFeedback(
            setOf(
                "bad1|UCBAD|D",
                "bad2|UCBAD|D",
                "good|UCBAD|L"
            )
        )

        assertTrue(feedback.likedChannelIds.contains("UCBAD"))
        assertFalse(feedback.blockedChannelIds.contains("UCBAD"))
    }
}
