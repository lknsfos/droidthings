package biz.qbsystems.droidthings.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private const val STAR = "M12,3.8 L14.5,9.1 L20.3,9.8 L16,13.8 L17.2,19.6 L12,16.7 L6.8,19.6 L8,13.8 L3.7,9.8 L9.5,9.1 Z"

/** Line icons on a 24 by 24 grid. */
object AppIcons {
    val Back = icon("M15,5 L8,12 L15,19")
    val Brush = icon("M20,4 L10.5,13.5 M9,12.5 C5.5,12 5.5,17 3,19 C7,20.5 12.5,20 11.8,15.3 Z")
    val Camera = icon("M3,8 H7.5 L9,5 H15 L16.5,8 H21 V19 H3 Z M12,10 A3.5,3.5 0 1 0 12.01,10")
    val Check = icon("M5,12.5 L10,17.5 L19,7")
    val Close = icon("M6,6 L18,18 M18,6 L6,18")
    val Computer = icon("M5,5 H19 V15 H5 Z M2.5,19 H21.5")
    val Copy = icon("M9,9 H20 V20 H9 Z M15,9 V4 H4 V15 H9")
    val Create = icon("M12,3.5 C12.8,9 15,11.2 20.5,12 C15,12.8 12.8,15 12,20.5 C11.2,15 9,12.8 3.5,12 C9,11.2 11.2,9 12,3.5 Z")
    val Delete = icon("M4,7 H20 M9,7 V4 H15 V7 M6,7 L7,20 H17 L18,7")
    val Expand = icon("M6,9 L12,15 L18,9")
    val Folder = icon("M3,6 H9.5 L11.5,8.5 H21 V19 H3 Z")
    val Gallery = icon("M4,4 H20 V20 H4 Z M4,16 L9,11 L14,16 L16.5,13.5 L20,17 M15.5,8.5 h0.01")
    val Grid = icon("M4,4 H10 V10 H4 Z M14,4 H20 V10 H14 Z M4,14 H10 V20 H4 Z M14,14 H20 V20 H14 Z")
    val Hide = icon("M4,4 L20,20 M9.5,5.8 C10.3,5.6 11.1,5.5 12,5.5 C15.5,5.5 19,7.5 21.5,12 C20.7,13.4 19.8,14.6 18.7,15.5 M15.8,17.7 C14.6,18.2 13.3,18.5 12,18.5 C8.5,18.5 5,16.5 2.5,12 C3.5,10.2 4.7,8.8 6.1,7.8 M10.2,10.3 A2.5,2.5 0 0 0 13.7,13.8")
    val List = icon("M4,5 H8 V9 H4 Z M4,15 H8 V19 H4 Z M12,7 H20 M12,17 H20")
    val More = icon("M5,12 h0.01 M12,12 h0.01 M19,12 h0.01", 2.8f)
    val Paste = icon("M9,5 H5 V20 H19 V5 H15 M9,3.5 H15 V7 H9 Z M12,10.5 V16 M9.5,13.5 L12,16 L14.5,13.5")
    val Queue = icon("M4,5 H20 M4,10 H20 M4,15 H11 M4,20 H11 M15,14 L20,17 L15,20 Z")
    val Refresh = icon("M19,8 A8,8 0 1 0 20,13 M19,3.5 V8 H14.5")
    val Save = icon("M12,4 V15 M8,11 L12,15 L16,11 M5,20 H19")
    val Share = icon("M12,15 V4 M8,8 L12,4 L16,8 M5,13 V20 H19 V13")
    val Star = icon(STAR)
    val StarFilled = icon(STAR, filled = true)
    val Tune = icon("M4,7 H13 M17,7 H20 M4,17 H7 M11,17 H20 M15,5 V9 M9,15 V19")
    val View = icon("M2.5,12 C5,7.5 8.5,5.5 12,5.5 C15.5,5.5 19,7.5 21.5,12 C19,16.5 15.5,18.5 12,18.5 C8.5,18.5 5,16.5 2.5,12 Z M12,9.5 A2.5,2.5 0 1 0 12.01,9.5")

    private fun icon(path: String, width: Float = 1.8f, filled: Boolean = false): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                addPathNodes(path), fill = if (filled) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
