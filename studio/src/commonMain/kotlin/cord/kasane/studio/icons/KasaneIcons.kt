package cord.kasane.studio.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Kasane Studio icon set (Lucide / Phosphor geometric 24x24 grid, 1.75px rounded strokes
 * plus solid active/transport glyphs). Replaces `material-icons-extended` across all clients.
 */
object KasaneIcons {
    private val black = SolidColor(Color.Black)

    private fun stroke(name: String, vararg paths: String): ImageVector =
        strokeWeighted(name, 1.75f, *paths)

    private fun strokeWeighted(name: String, width: Float, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (d in paths) {
                addPath(
                    pathData = PathParser().parsePathString(d).toNodes(),
                    fill = null,
                    stroke = black,
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private fun solid(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (d in paths) {
                addPath(
                    pathData = PathParser().parsePathString(d).toNodes(),
                    fill = black,
                    pathFillType = PathFillType.NonZero,
                )
            }
        }.build()

    private fun softSolid(name: String, fillType: PathFillType, path: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = black,
                pathFillType = fillType,
                stroke = black,
                strokeLineWidth = 1f,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    // Navigation & Shell
    val Home by lazy { stroke("Home", "M3 10.5L12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z") }
    val HomeFilled by lazy { softSolid("HomeFilled", PathFillType.NonZero, "M3 10.5L12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z") }
    val Search by lazy { stroke("Search", "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M20 20l-3.9-3.9") }
    val SearchFilled by lazy {
        ImageVector.Builder(
            name = "SearchFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(pathData = PathParser().parsePathString("M11 3.75a7.25 7.25 0 1 0 0 14.5a7.25 7.25 0 1 0 0-14.5z").toNodes(), fill = black)
            addPath(
                pathData = PathParser().parsePathString("M16.4 16.4L20.2 20.2").toNodes(),
                fill = null,
                stroke = black,
                strokeLineWidth = 2.6f,
                strokeLineCap = StrokeCap.Round,
            )
        }.build()
    }
    val Library by lazy { stroke("Library", "M16 6l4 14", "M12 6v14", "M8 8v12", "M4 4v16") }
    val LibraryFilled by lazy {
        solid(
            "LibraryFilled",
            "M4 3.5h0.8a1 1 0 0 1 1 1v15a1 1 0 0 1 -1 1h-0.8a1 1 0 0 1 -1 -1v-15a1 1 0 0 1 1 -1z",
            "M8 7.5h0.8a1 1 0 0 1 1 1v11a1 1 0 0 1 -1 1h-0.8a1 1 0 0 1 -1 -1v-11a1 1 0 0 1 1 -1z",
            "M12 5.5h0.8a1 1 0 0 1 1 1v13a1 1 0 0 1 -1 1h-0.8a1 1 0 0 1 -1 -1v-13a1 1 0 0 1 1 -1z",
            "M15.27 6.46L17.38 5.86A0.6 0.6 0 0 1 18.12 6.27L21.75 19.03A0.6 0.6 0 0 1 21.34 19.77L19.23 20.37A0.6 0.6 0 0 1 18.49 19.96L14.86 7.20A0.6 0.6 0 0 1 15.27 6.46z",
        )
    }
    val Settings by lazy { stroke("Settings", "M10.34 5.30L10.46 2.73L13.54 2.73L13.66 5.30A6.9 6.9 0 0 1 15.56 6.09L17.47 4.35L19.65 6.53L17.91 8.44A6.9 6.9 0 0 1 18.70 10.34L21.27 10.46L21.27 13.54L18.70 13.66A6.9 6.9 0 0 1 17.91 15.56L19.65 17.47L17.47 19.65L15.56 17.91A6.9 6.9 0 0 1 13.66 18.70L13.54 21.27L10.46 21.27L10.34 18.70A6.9 6.9 0 0 1 8.44 17.91L6.53 19.65L4.35 17.47L6.09 15.56A6.9 6.9 0 0 1 5.30 13.66L2.73 13.54L2.73 10.46L5.30 10.34A6.9 6.9 0 0 1 6.09 8.44L4.35 6.53L6.53 4.35L8.44 6.09A6.9 6.9 0 0 1 10.34 5.30z M12.00 9.10a2.90 2.90 0 1 0 0 5.80a2.90 2.90 0 1 0 0 -5.80z") }
    val SettingsFilled by lazy { softSolid("SettingsFilled", PathFillType.EvenOdd, "M10.22 4.82L10.36 2.14L13.64 2.14L13.78 4.82A7.4 7.4 0 0 1 15.82 5.66L17.81 3.86L20.14 6.19L18.34 8.18A7.4 7.4 0 0 1 19.18 10.22L21.86 10.36L21.86 13.64L19.18 13.78A7.4 7.4 0 0 1 18.34 15.82L20.14 17.81L17.81 20.14L15.82 18.34A7.4 7.4 0 0 1 13.78 19.18L13.64 21.86L10.36 21.86L10.22 19.18A7.4 7.4 0 0 1 8.18 18.34L6.19 20.14L3.86 17.81L5.66 15.82A7.4 7.4 0 0 1 4.82 13.78L2.14 13.64L2.14 10.36L4.82 10.22A7.4 7.4 0 0 1 5.66 8.18L3.86 6.19L6.19 3.86L8.18 5.66A7.4 7.4 0 0 1 10.22 4.82z M12.00 8.70a3.30 3.30 0 1 0 0 6.60a3.30 3.30 0 1 0 0 -6.60z") }

    // Arrows & Chevrons
    val ArrowBack by lazy { stroke("ArrowBack", "M19 12H5", "M12 19l-7-7 7-7") }
    val ArrowUp by lazy { stroke("ArrowUp", "M12 19V5", "M5 12l7-7 7 7") }
    val ArrowDown by lazy { stroke("ArrowDown", "M12 5v14", "M19 12l-7 7-7-7") }
    val ChevronLeft by lazy { stroke("ChevronLeft", "M15 18l-6-6 6-6") }
    val ChevronRight by lazy { stroke("ChevronRight", "M9 18l6-6-6-6") }
    val ChevronUp by lazy { stroke("ChevronUp", "M18 15l-6-6-6 6") }
    val ChevronDown by lazy { stroke("ChevronDown", "M6 9l6 6 6-6") }

    // Common Actions
    val Close by lazy { stroke("Close", "M18 6L6 18", "M6 6l12 12") }
    val Check by lazy { stroke("Check", "M20 6L9 17l-5-5") }
    val Add by lazy { stroke("Add", "M12 5v14", "M5 12h14") }
    val MoreVert by lazy { solid("MoreVert", "M12 5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z", "M12 10.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z", "M12 16a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z") }
    val Delete by lazy { stroke("Delete", "M3 6h18", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6", "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2") }
    val RemoveCircle by lazy { stroke("RemoveCircle", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M8 12h8") }
    val Refresh by lazy { stroke("Refresh", "M21 12a9 9 0 1 1-2.64-6.36", "M21 3v6h-6") }
    val Share by lazy { stroke("Share", "M18 5a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M6 12a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M18 13a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M8.59 13.51l6.83 3.98", "M15.41 6.51l-6.82 3.98") }
    val Upload by lazy { stroke("Upload", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M17 8l-5-5-5 5", "M12 3v12") }
    val Expand by lazy { stroke("Expand", "M15 3h6v6", "M9 21H3v-6", "M21 3l-7 7", "M3 21l7-7") }
    val CompareArrows by lazy { stroke("CompareArrows", "M8 3L4 7l4 4", "M4 7h16", "M16 21l4-4-4-4", "M20 17H4") }

    // Playback Transport
    val Play by lazy { solid("Play", "M6 4l15 8-15 8z") }
    val PlayOutline by lazy { stroke("PlayOutline", "M6 4l14 8-14 8z") }
    val Pause by lazy { solid("Pause", "M6 4h4v16H6z", "M14 4h4v16h-4z") }
    val SkipNext by lazy { solid("SkipNext", "M5 4l10 8-10 8z", "M17 5h2v14h-2z") }
    val SkipPrevious by lazy { solid("SkipPrevious", "M19 20L9 12l10-8z", "M5 5h2v14H5z") }
    val PlayCircle by lazy { stroke("PlayCircle", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M10 8l6 4-6 4z") }
    val Shuffle by lazy { stroke("Shuffle", "M16 3h5v5", "M4 20L21 3", "M21 16v5h-5", "M15 15l6 6", "M4 4l5 5") }
    val Repeat by lazy { stroke("Repeat", "M17 2l4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "M7 22l-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3") }
    val RepeatOne by lazy { stroke("RepeatOne", "M17 2l4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "M7 22l-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3", "M11 10h1v4") }

    // Volume & Audio
    val VolumeUp by lazy { stroke("VolumeUp", "M11 5L6 9H2v6h4l5 4z", "M15.54 8.46a5 5 0 0 1 0 7.07", "M19.07 4.93a10 10 0 0 1 0 14.14") }
    val VolumeDown by lazy { stroke("VolumeDown", "M11 5L6 9H2v6h4l5 4z", "M15.54 8.46a5 5 0 0 1 0 7.07") }
    val VolumeOff by lazy { stroke("VolumeOff", "M11 5L6 9H2v6h4l5 4z", "M22 9l-6 6", "M16 9l6 6") }
    val GraphicEq by lazy { stroke("GraphicEq", "M4 10v4", "M8 6v12", "M12 3v18", "M16 8v8", "M20 10v4") }
    val Tune by lazy { stroke("Tune", "M4 21v-7", "M4 10V3", "M12 21v-9", "M12 8V3", "M20 21v-5", "M20 12V3", "M2 14h4", "M10 8h4", "M18 16h4") }
    val Radio by lazy { stroke("Radio", "M12 12a1 1 0 1 0 0 .01", "M16.24 7.76a6 6 0 0 1 0 8.49", "M7.76 16.24a6 6 0 0 1 0-8.49", "M19.07 4.93a10 10 0 0 1 0 14.14", "M4.93 19.07a10 10 0 0 1 0-14.14") }
    val Lyrics by lazy { stroke("Lyrics", "M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3z", "M19 10v2a7 7 0 0 1-14 0v-2", "M12 19v3", "M8 22h8") }

    // Queue, Playlists & Downloads
    val PlaylistAdd by lazy { stroke("PlaylistAdd", "M11 6H3", "M11 12H3", "M11 18H3", "M18 10v8", "M14 14h8") }
    val PlaylistPlay by lazy { stroke("PlaylistPlay", "M15 6H3", "M15 12H3", "M11 18H3", "M16 14l5 3-5 3z") }
    val QueueMusic by lazy { stroke("QueueMusic", "M21 6H3", "M15 12H3", "M15 18H3", "M19 16a2 2 0 1 0 0 4a2 2 0 0 0 0-4z", "M21 18v-7") }
    val Sort by lazy { stroke("Sort", "M3 6h18", "M6 12h12", "M10 18h4") }
    val Download by lazy { stroke("Download", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M7 10l5 5 5-5", "M12 15V3") }
    val DownloadDone by lazy { stroke("DownloadDone", "M5 12l4 4L19 6", "M5 20h14") }
    val CloudDownload by lazy { stroke("CloudDownload", "M12 13v8", "M9 18l3 3 3-3", "M20 16.58A5 5 0 0 0 18 7h-1.26A8 8 0 1 0 4 15.25") }
    val CloudOff by lazy { stroke("CloudOff", "M2 2l20 20", "M5.78 5.78A8 8 0 0 0 4 15.25", "M20 16.58A5 5 0 0 0 18 7h-1.26a8 8 0 0 0-7.06-4.27") }

    // Likes, Bookmarks & Feedback
    val Favorite by lazy { stroke("Favorite", "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2c-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z") }
    val FavoriteFilled by lazy { solid("FavoriteFilled", "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2c-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z") }
    val Bookmark by lazy { stroke("Bookmark", "M19 21l-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z") }
    val BookmarkFilled by lazy { solid("BookmarkFilled", "M19 21l-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z") }
    val ThumbDown by lazy { stroke("ThumbDown", "M17 14V2", "M9 18.12L10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z") }
    val ThumbDownFilled by lazy {
        solid(
            "ThumbDownFilled",
            "M18 2h2a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2z",
            "M9 18.12L10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H16v12h-.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z",
        )
    }

    // Music Metadata, Devices & Settings
    val MusicNote by lazy { stroke("MusicNote", "M9 18V5l12-2v13", "M6 15a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M18 13a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    val Album by lazy { stroke("Album", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    val Person by lazy { stroke("Person", "M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2", "M12 3a4 4 0 1 0 0 8a4 4 0 1 0 0-8z") }
    val AccountCircle by lazy { stroke("AccountCircle", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M18 18.7a6 6 0 0 0-12 0", "M12 7a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    val History by lazy { stroke("History", "M3 12a9 9 0 1 0 3-6.7L3 8", "M3 3v5h5", "M12 7v5l4 2") }
    val FolderOpen by lazy { stroke("FolderOpen", "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z") }
    val Folder by lazy { stroke("Folder", "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z") }
    val DragHandle by lazy { stroke("DragHandle", "M4 9h16", "M4 15h16") }
    val Downloading by lazy { stroke("Downloading", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 8v8", "M8.5 12.5L12 16l3.5-3.5") }
    val ErrorOutline by lazy { stroke("ErrorOutline", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 8v4", "M12 16h.01") }
    val QuestionMark by lazy { stroke("QuestionMark", "M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3", "M12 17h.01") }
    val FileSearch by lazy { stroke("FileSearch", "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z", "M14 2v6h6", "M11.5 11.5a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5z", "M15 17l-1.7-1.7") }
    val Devices by lazy { stroke("Devices", "M18 8h2a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z", "M2 6h14a1 1 0 0 1 1 1v1H4v7h7v2H2a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z") }
    val Computer by lazy { stroke("Computer", "M20 16V7a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v9m16 0H4m16 0l1.28 2.55a1 1 0 0 1-.9 1.45H3.62a1 1 0 0 1-.9-1.45L4 16") }
    val Smartphone by lazy { stroke("Smartphone", "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01") }
    val Tablet by lazy { stroke("Tablet", "M6 2h12a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01") }
    val Lock by lazy { stroke("Lock", "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z", "M7 11V7a5 5 0 0 1 10 0v4") }
    val Palette by lazy { stroke("Palette", "M12 2a10 10 0 0 0 0 20c1.1 0 2-.9 2-2v-.5c0-.5.2-1 .5-1.3c.4-.4.9-.5 1.4-.5H18a4 4 0 0 0 4-4A10 10 0 0 0 12 2z", "M8 10h.01", "M12 7h.01", "M16 10h.01") }
    val Info by lazy { stroke("Info", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 16v-4", "M12 8h.01") }
    val Warning by lazy { stroke("Warning", "M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z", "M12 9v4", "M12 17h.01") }
    val Translate by lazy { stroke("Translate", "M5 8l6 6", "M4 14l6-6 2-3", "M2 5h12", "M7 2h1", "M22 22l-5-10-5 10", "M14 18h6") }
    val Label by lazy { stroke("Label", "M20.59 13.41l-7.17 7.17a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z", "M7 7h.01") }
    val Sparkles by lazy { stroke("Sparkles", "M12 3l1.9 5.8L20 11l-6.1 2.2L12 19l-1.9-5.8L4 11l6.1-2.2z") }
    val SparklesMotion by lazy { stroke("SparklesMotion", "M13 3l1.6 4.8L19.5 9.5l-4.9 1.7L13 16l-1.6-4.8L6.5 9.5l4.9-1.7z", "M5 17l.8 2.2L8 20l-2.2.8L5 23l-.8-2.2L2 20l2.2-.8z") }
    val Bolt by lazy { stroke("Bolt", "M13 2L3 14h9l-1 8 10-12h-9z") }
    val Flame by lazy { stroke("Flame", "M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.38-.5-2-1-3-1.07-2.14-.22-4.05 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.15.43-2.29 1-3a2.5 2.5 0 0 0 2.5 2.5z") }
    val WaterDrop by lazy { stroke("WaterDrop", "M12 2.69l5.66 5.66a8 8 0 1 1-11.31 0z") }
    val Sun by lazy { stroke("Sun", "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 2v2", "M12 20v2", "M4.93 4.93l1.41 1.41", "M17.66 17.66l1.41 1.41", "M2 12h2", "M20 12h2", "M6.34 17.66l-1.41 1.41", "M19.07 4.93l-1.41 1.41") }
    val Wind by lazy { stroke("Wind", "M17.7 7.7a2.5 2.5 0 1 1 1.8 4.3H2", "M9.6 4.6A2 2 0 1 1 11 8H2", "M12.6 19.4A2 2 0 1 0 14 16H2") }
    val Spa by lazy { stroke("Spa", "M12 22c4-4 6-8 6-12a6 6 0 0 0-12 0c0 4 2 8 6 12z", "M12 22c-4-1.5-8-4-9-8c3 0 6 1.5 9 4", "M12 22c4-1.5 8-4 9-8c-3 0-6 1.5-9 4") }
    val Target by lazy { stroke("Target", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 6a6 6 0 1 0 0 12a6 6 0 1 0 0-12z", "M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0-4z") }
    val Ear by lazy { stroke("Ear", "M6 8.5a6.5 6.5 0 1 1 13 0c0 6-6 6-6 10a3.5 3.5 0 1 1-7 0", "M15 8.5a2.5 2.5 0 0 0-5 0v1a2 2 0 1 1 0 4") }

    // Studio 2.0 additions
    val PanelLeft by lazy { stroke("PanelLeft", "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M9 4v16") }
    val PanelRight by lazy { stroke("PanelRight", "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M15 4v16") }
    val CheckCircle by lazy { stroke("CheckCircle", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M8.5 12.5l2.5 2.5 4.5-5") }
    val Blend by lazy { stroke("Blend", "M9 5a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M15 5a7 7 0 1 0 0 14a7 7 0 1 0 0-14z") }
    val Waves by lazy { stroke("Waves", "M2 12c2-3 4-3 6 0s4 3 6 0 4-3 6 0 2 1.5 2 1.5", "M2 7c2-3 4-3 6 0s4 3 6 0 4-3 6 0", "M2 17c2-3 4-3 6 0s4 3 6 0 4-3 6 0") }
    val Grid by lazy { stroke("Grid", "M3 3h7v7H3z", "M14 3h7v7h-7z", "M14 14h7v7h-7z", "M3 14h7v7H3z") }
    val ArrowUpDown by lazy { stroke("ArrowUpDown", "M21 16l-4 4-4-4", "M17 20V4", "M3 8l4-4 4 4", "M7 4v16") }
    val Globe by lazy { stroke("Globe", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M2 12h20", "M12 2a15.3 15.3 0 0 1 4 10a15.3 15.3 0 0 1-4 10a15.3 15.3 0 0 1-4-10a15.3 15.3 0 0 1 4-10z") }
    val Rows by lazy { stroke("Rows", "M8 6h13", "M8 12h13", "M8 18h13", "M3 6h.01", "M3 12h.01", "M3 18h.01") }
}
