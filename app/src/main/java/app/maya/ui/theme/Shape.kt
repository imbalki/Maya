package app.maya.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object MayaShapes {
    /** Cards and sheets. */
    val Card = RoundedCornerShape(20.dp)

    /** Buttons, chips and the text box. */
    val Pill = RoundedCornerShape(28.dp)

    /** The 44dp icon tile in a card row. */
    val Tile = RoundedCornerShape(14.dp)
}

val MayaMaterialShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = MayaShapes.Card,
    large = MayaShapes.Card,
    extraLarge = MayaShapes.Pill,
)
