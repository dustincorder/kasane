package cord.kasane.music.provider

import kotlin.test.Test
import kotlin.test.assertEquals

class ArtworkSizingTest {

    @Test fun resizesSquareGoogleArtworkUrl() {
        val url = "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
            ArtworkSizing.sized(url, 544),
        )
    }

    @Test fun upgradesLowJpegQualityFlagToL90() {
        val url = "https://lh3.googleusercontent.com/abc=w120-h120-l50-rj"
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
            ArtworkSizing.sized(url, 500),
        )
    }

    @Test fun resizesSingleDimensionGoogleArtworkUrl() {
        val url = "https://yt3.ggpht.com/avatar=s120-c-k-c0x00ffffff-no-rj"
        assertEquals(
            "https://yt3.ggpht.com/avatar=s800-c-k-c0x00ffffff-no-rj",
            ArtworkSizing.sized(url, 800),
        )
    }

    @Test fun preservesTrailingQueryStringWhenResizing() {
        val url = "https://lh3.googleusercontent.com/abc=w120-h120-l60-rj?foo=1"
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w800-h800-l90-rj?foo=1",
            ArtworkSizing.sized(url, 700),
        )
    }

    @Test fun leavesNonGoogleUrlUntouched() {
        val url = "https://i.ytimg.com/vi/abc/hqdefault.jpg"
        assertEquals(url, ArtworkSizing.sized(url, 800))
    }
}
