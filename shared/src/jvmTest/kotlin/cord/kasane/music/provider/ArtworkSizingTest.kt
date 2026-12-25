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

    @Test fun resizesTokenizedGoogleUrlsWithUnderscoreAndCropFlags() {
        val dc = "https://yt3.ggpht.com/abc=w120-h120-l90-rj-dcA_bC123"
        assertEquals(
            "https://yt3.ggpht.com/abc=w800-h800-l90-rj-dcA_bC123",
            ArtworkSizing.sized(dc, 800),
        )
        val crop = "https://lh3.googleusercontent.com/abc=w120-h120-p-l90-rj-fcrop64=1,00005a57ffffa5a8"
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w800-h800-p-l90-rj-fcrop64=1,00005a57ffffa5a8",
            ArtworkSizing.sized(crop, 800),
        )
    }

    @Test fun candidatesUpgradeYtimgVideoThumbnailsWithFallback() {
        val url = "https://i.ytimg.com/vi/Fp0UWqgRavY/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3lzA1jPlUkuWCoKvj8KBmwt39aqiQ"
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/Fp0UWqgRavY/maxresdefault.jpg",
                "https://i.ytimg.com/vi/Fp0UWqgRavY/hq720.jpg",
                url,
            ),
            ArtworkSizing.candidates(url, 800),
        )
    }

    @Test fun resizesSquareGoogleUrlsWithIntermediateFlagsAndUpgradesYtimgAt240() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-c-h544-l90-rj",
            ArtworkSizing.sized("https://lh3.googleusercontent.com/abc=w120-c-h120-l90-rj", 500),
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w800-p-h800",
            ArtworkSizing.sized("https://lh3.googleusercontent.com/abc=w120-p-h120", 800),
        )
        val ytUrl = "https://i.ytimg.com/vi/Fp0UWqgRavY/hqdefault.jpg"
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/Fp0UWqgRavY/maxresdefault.jpg",
                "https://i.ytimg.com/vi/Fp0UWqgRavY/hq720.jpg",
                ytUrl,
            ),
            ArtworkSizing.candidates(ytUrl, 240),
        )
    }
}
