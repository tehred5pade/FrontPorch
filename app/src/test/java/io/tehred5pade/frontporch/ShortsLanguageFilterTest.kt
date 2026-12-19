package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.util.ShortsLanguageFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsLanguageFilterTest {

    private fun inLang(title: String, lang: String, channel: String = "Some Creator") =
        ShortsLanguageFilter.isLikelyInLanguage(title, channel, lang)

    @Test
    fun englishPassesForEnglishSelection() {
        assertTrue(inLang("POV: you won't believe what my cat did when I got home", "en"))
        assertTrue(inLang("How to fold a fitted sheet in 30 seconds", "en"))
        assertTrue(inLang("Wait for it... the ending will shock you", "en"))
        assertTrue(inLang("Beyoncé live at the stadium", "en"))
        assertTrue(inLang("cat jumpscare", "en"))
    }

    @Test
    fun latinNonEnglishBlockedForEnglishSelection() {
        assertFalse(inLang("Mira lo que pasó cuando abrí la puerta de mi casa", "en")) // Spanish
        assertFalse(inLang("Olha o que aconteceu quando eu abri a porta da minha casa", "en")) // Portuguese
        assertFalse(inLang("Regarde ce qui se passe quand je rentre à la maison", "en")) // French
        assertFalse(inLang("Schau dir an, was passiert, wenn ich nach Hause komme", "en")) // German
        assertFalse(inLang("Guarda cosa succede quando torno a casa stasera", "en")) // Italian
        assertFalse(inLang("Kijk wat er gebeurt als ik de deur van mijn huis open", "en")) // Dutch
        assertFalse(inLang("Zobacz co się dzieje, kiedy otwieram drzwi mojego domu", "en")) // Polish
        assertFalse(inLang("Evimin kapısını açtığımda ne olduğunu izle", "en")) // Turkish
        assertFalse(inLang("Xem chuyện gì xảy ra khi tôi mở cửa nhà mình", "en")) // Vietnamese
        assertFalse(inLang("Lihat apa yang terjadi ketika aku membuka pintu rumahku", "en")) // Indonesian
    }

    @Test
    fun selectedLanguagePassesAndOthersBlock() {
        // Spanish selected: Spanish passes, English and French block.
        assertTrue(inLang("Mira lo que pasó cuando abrí la puerta de mi casa", "es"))
        assertFalse(inLang("How to fold a fitted sheet in 30 seconds", "es"))
        assertFalse(inLang("Regarde ce qui se passe quand je rentre à la maison", "es"))
        // French selected.
        assertTrue(inLang("Regarde ce qui se passe quand je rentre à la maison", "fr"))
        assertFalse(inLang("Mira lo que pasó cuando abrí la puerta de mi casa", "fr"))
        // Polish selected.
        assertTrue(inLang("Zobacz co się dzieje, kiedy otwieram drzwi mojego domu", "pl"))
        assertFalse(inLang("How to fold a fitted sheet in 30 seconds", "pl"))
    }

    @Test
    fun nonLatinScriptsFollowSelection() {
        // Japanese (kana+kanji) passes for ja, blocks for en/ko.
        assertTrue(inLang("私の部屋のドアを開けたときの様子", "ja"))
        assertFalse(inLang("私の部屋のドアを開けたときの様子", "en"))
        assertFalse(inLang("私の部屋のドアを開けたときの様子", "ko"))
        // Pure kana passes only for ja (not zh).
        assertTrue(inLang("ドアをあけたときのようす", "ja"))
        assertFalse(inLang("ドアをあけたときのようす", "zh"))
        // Han-only passes for zh and ja (ambiguous), blocks for en.
        assertTrue(inLang("我打开房门的瞬间", "zh"))
        assertTrue(inLang("我打开房门的瞬间", "ja"))
        assertFalse(inLang("我打开房门的瞬间", "en"))
        // Korean.
        assertTrue(inLang("내 방 문을 열었을 때 일어난 일", "ko"))
        assertFalse(inLang("내 방 문을 열었을 때 일어난 일", "ja"))
        // Russian (Cyrillic).
        assertTrue(inLang("Смотри, что случилось, когда я открыл дверь своего дома", "ru"))
        assertFalse(inLang("Смотри, что случилось, когда я открыл дверь своего дома", "en"))
        // Arabic.
        assertTrue(inLang("شاهد ما حدث عندما فتحت باب منزلي", "ar"))
        assertFalse(inLang("شاهد ما حدث عندما فتحت باب منزلي", "en"))
        // Thai.
        assertTrue(inLang("ดูว่าเกิดอะไรขึ้นเมื่อฉันเปิดประตูบ้าน", "th"))
        assertFalse(inLang("ดูว่าเกิดอะไรขึ้นเมื่อฉันเปิดประตูบ้าน", "en"))
        // Hebrew matches no selectable language: blocked for every selection.
        assertFalse(inLang("תראה מה קרה כשפתחתי את דלת הבית שלי", "en"))
        assertFalse(inLang("תראה מה קרה כשפתחתי את דלת הבית שלי", "ar"))
    }

    @Test
    fun devanagariSplitBetweenHindiAndMarathi() {
        val hindi = "यह वीडियो देखो और सीखो कि घर पर खाना कैसे बनाते हैं"
        val marathi = "आज मी घरी आहे आणि खूप आनंदी आहे"
        assertTrue(inLang(hindi, "hi"))
        assertFalse(inLang(hindi, "mr"))
        assertTrue(inLang(marathi, "mr"))
        assertFalse(inLang(marathi, "hi"))
        // Devanagari blocks for unrelated selections.
        assertFalse(inLang(hindi, "en"))
    }

    @Test
    fun ambiguousTitlesPass() {
        // No markers either way (names/emoji): cannot tell, so do not block.
        assertTrue(inLang("😂😂😂", "en"))
        assertTrue(inLang("MrBeast", "en"))
        assertTrue(inLang("", "en"))
        assertTrue(inLang("cat jumpscare", "es"))
    }

    @Test
    fun autoAndBlankKeepEnglishExpectation() {
        assertFalse(inLang("Mira lo que pasó en mi casa", "auto"))
        assertFalse(inLang("Mira lo que pasó en mi casa", ""))
        assertTrue(inLang("How to fold a fitted sheet in 30 seconds", "auto"))
        // Legacy wrapper delegates with the same semantics.
        assertTrue(ShortsLanguageFilter.isLikelyEnglish("How to fold a fitted sheet", "Creator", "en"))
        assertFalse(ShortsLanguageFilter.isLikelyEnglish("Mira lo que pasó en mi casa", "Creator", "en"))
        assertTrue(ShortsLanguageFilter.isLikelyEnglish("Mira lo que pasó en mi casa", "Creator", "es"))
    }
}
