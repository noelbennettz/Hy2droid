package us.leaf3stones.hy2droid.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons shared with hy2desk, plus the few Android-only actions. */
object HyIcons {
    private fun stroke(name: String, vararg paths: String, width: Float = 1.8f): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (p in paths) {
                addPath(
                    pathData = addPathNodes(p),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private fun filled(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            for (p in paths) {
                addPath(pathData = addPathNodes(p), fill = SolidColor(Color.Black))
            }
        }.build()

    val Power: ImageVector by lazy {
        stroke("Power", "M12 3v9", "M6.3 6.8a8 8 0 1 0 11.4 0", width = 1.8f)
    }
    val Plus: ImageVector by lazy {
        stroke("Plus", "M12 5v14", "M5 12h14", width = 1.9f)
    }
    val Settings: ImageVector by lazy {
        stroke(
            "Settings",
            "M19.4 15a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.9-.3 1.7 1.7 0 0 0-" +
                "1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.9.3l-.1.1a2 2 0 1 1-2.8-2.8l.1" +
                "-.1a1.7 1.7 0 0 0 .3-1.9 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0" +
                " 0-.3-1.9l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.9.3h.1a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 " +
                "1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.9-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-." +
                "3 1.9v.1a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z",
            "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
            width = 1.7f,
        )
    }
    val MoreVert: ImageVector by lazy {
        filled(
            "MoreVert",
            "M12 3.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6z",
            "M12 10.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6z",
            "M12 17.2a1.8 1.8 0 1 1 0 3.6 1.8 1.8 0 0 1 0-3.6z",
        )
    }
    val ArrowBack: ImageVector by lazy {
        stroke("ArrowBack", "M19 12H5", "M11 18l-6-6 6-6")
    }
    val ChevronRight: ImageVector by lazy {
        stroke("ChevronRight", "M9 6l6 6-6 6")
    }
    val ChevronDown: ImageVector by lazy {
        stroke("ChevronDown", "M6 9l6 6 6-6")
    }
    val ChevronUp: ImageVector by lazy {
        stroke("ChevronUp", "M6 15l6-6 6 6")
    }
    val Close: ImageVector by lazy {
        stroke("Close", "M6 6l12 12", "M18 6L6 18")
    }
    val Delete: ImageVector by lazy {
        stroke("Delete", "M4 7h16", "M9 7V5h6v2", "M6 7l1 13h10l1-13", "M10 11v6", "M14 11v6", width = 1.7f)
    }
    val OpenInNew: ImageVector by lazy {
        stroke("OpenInNew", "M14 4h6v6", "M20 4l-9 9", "M18 14v6H4V6h6")
    }
}
