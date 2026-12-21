package cord.kasane.studio.layout

/** Width classes of docs/design-system.md §8. */
enum class WindowWidthClass { Compact, Medium, Expanded, Large }

fun windowWidthClass(widthDp: Int) = when {
    widthDp < 600 -> WindowWidthClass.Compact
    widthDp < 840 -> WindowWidthClass.Medium
    widthDp < 1200 -> WindowWidthClass.Expanded
    else -> WindowWidthClass.Large
}

/** What the user chose for the desktop sidebar. Persisted; adaptation never rewrites it. */
enum class SidebarPref { Expanded, Compact, Hidden }
/** What the user chose for the Now Playing panel. Persisted; adaptation never rewrites it. */
enum class NowPlayingPref { Shown, Hidden }

data class LayoutPrefs(val sidebar: SidebarPref = SidebarPref.Expanded, val nowPlayingPanel: NowPlayingPref = NowPlayingPref.Hidden)

enum class SidebarMode { Expanded, Compact, Hidden }
/** Inline = next to the content, Drawer = overlay with a scrim, Off = not shown. */
enum class NowPlayingMode { Inline, Drawer, Off }

/** The layout actually drawn for one window width. */
data class EffectiveLayout(
    val sidebar: SidebarMode,
    val sidebarWidthDp: Int,
    val nowPlaying: NowPlayingMode,
    val nowPlayingWidthDp: Int,
    val useBottomNavigation: Boolean,
    val contentWidthDp: Int,
)

object PanelMetrics {
    const val CONTENT_MIN = 640
    const val NOW_PLAYING = 380
    const val SIDEBAR_COMPACT = 64
    const val SIDEBAR_EXPANDED = 232
    const val SIDEBAR_EXPANDED_LARGE = 260
    const val LARGE_FROM = 1700
    const val BOTTOM_NAV_BELOW = 560
}

/**
 * Derives the drawn layout from the user's preference and the window width (docs/design-system.md §10). Pure: the
 * preference is an input only, so growing the window restores exactly what the user chose.
 *
 * Priority: content (640 dp) first, then the Now Playing panel, then the sidebar width. The panel becomes a drawer when it
 * cannot sit inline next to the icon sidebar; the sidebar is Expanded only if it fits next to the content and an inline panel;
 * below 560 dp navigation moves to the bottom bar.
 */
fun adaptPanels(windowWidthDp: Int, prefs: LayoutPrefs): EffectiveLayout {
    val bottom = windowWidthDp < PanelMetrics.BOTTOM_NAV_BELOW
    val iconWidth = if (bottom || prefs.sidebar == SidebarPref.Hidden) 0 else PanelMetrics.SIDEBAR_COMPACT
    val panelWanted = prefs.nowPlayingPanel == NowPlayingPref.Shown
    val inline = panelWanted && !bottom && windowWidthDp - iconWidth - PanelMetrics.NOW_PLAYING >= PanelMetrics.CONTENT_MIN
    val panelWidth = if (inline) PanelMetrics.NOW_PLAYING else 0
    val expandedWidth = if (windowWidthDp >= PanelMetrics.LARGE_FROM) PanelMetrics.SIDEBAR_EXPANDED_LARGE else PanelMetrics.SIDEBAR_EXPANDED
    val mode = when {
        bottom || prefs.sidebar == SidebarPref.Hidden -> SidebarMode.Hidden
        prefs.sidebar == SidebarPref.Expanded && windowWidthDp - expandedWidth - panelWidth >= PanelMetrics.CONTENT_MIN -> SidebarMode.Expanded
        else -> SidebarMode.Compact
    }
    val sidebarWidth = when (mode) { SidebarMode.Expanded -> expandedWidth; SidebarMode.Compact -> PanelMetrics.SIDEBAR_COMPACT; SidebarMode.Hidden -> 0 }
    return EffectiveLayout(
        sidebar = mode, sidebarWidthDp = sidebarWidth,
        nowPlaying = when { !panelWanted -> NowPlayingMode.Off; inline -> NowPlayingMode.Inline; else -> NowPlayingMode.Drawer },
        nowPlayingWidthDp = PanelMetrics.NOW_PLAYING,
        useBottomNavigation = bottom,
        contentWidthDp = windowWidthDp - sidebarWidth - panelWidth,
    )
}

/** `Ctrl+B`: Expanded and Compact swap; from Hidden the sidebar returns Expanded. Acts on the preference, not on the drawn state. */
fun LayoutPrefs.toggleSidebarWidth(): LayoutPrefs = copy(sidebar = if (sidebar == SidebarPref.Expanded) SidebarPref.Compact else SidebarPref.Expanded)

/** `Ctrl+Shift+B`: hides the sidebar, or restores it (Expanded). */
fun LayoutPrefs.toggleSidebarHidden(): LayoutPrefs = copy(sidebar = if (sidebar == SidebarPref.Hidden) SidebarPref.Expanded else SidebarPref.Hidden)

/** `Ctrl+J` and the toolbar button: the Now Playing panel, independently of the sidebar. */
fun LayoutPrefs.toggleNowPlaying(): LayoutPrefs =
    copy(nowPlayingPanel = if (nowPlayingPanel == NowPlayingPref.Shown) NowPlayingPref.Hidden else NowPlayingPref.Shown)

fun LayoutPrefs.reset(): LayoutPrefs = LayoutPrefs()
