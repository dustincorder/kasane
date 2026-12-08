package cord.kasane.music

import cord.kasane.music.playback.WatchReport
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

class WatchReportLocaleTest {
    @Test fun pingNumbersUseADotInDecimalCommaLocales() {
        val saved = Locale.getDefault()
        try {
            for (tag in listOf("ru-UA", "de-DE", "fr-FR")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                val url = WatchReport.url("https://www.youtube.com/api/stats/watchtime?ns=yt&cpn=abc", 31.6, 211.2, 33.05)!!
                assertTrue("cmt=31.600" in url && "rt=33.050" in url && ',' !in url, "$tag: $url")
            }
        } finally { Locale.setDefault(saved) }
    }
}
