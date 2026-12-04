package com.example.focusguardv2.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black),
        pathFillType = PathFillType.EvenOdd)
    .build()

internal object FocusIcons {
    val Home = icon("Home", "M12,3L3,10v10h6v-6h6v6h6V10z")
    val Records = icon("Records", "M4,19h16v2H4zM5,11h3v6H5zM10.5,4h3v13h-3zM16,8h3v9h-3z")
    val Chat = icon("Chat", "M4,4h16a2,2 0,0 1,2 2v10a2,2 0,0 1,-2 2H8l-5,4V5a1,1 0,0 1,1 -1zM7,8v2h11V8zM7,12v2h7v-2z")
    val Settings = icon("Settings", "M19.4,13a8,8 0,0 0,0 -2l2,-1.6 -2,-3.4 -2.3,0.9a7,7 0,0 0,-1.7 -1L15,3H9L8.6,5.9a7,7 0,0 0,-1.7 1L4.6,6l-2,3.4 2,1.6a8,8 0,0 0,0 2l-2,1.6 2,3.4 2.3,-0.9a7,7 0,0 0,1.7 1L9,21h6l0.4,-2.9a7,7 0,0 0,1.7 -1l2.3,0.9 2,-3.4zM12,9a3,3 0,1 1,0 6,3 3,0 0,1 0,-6z")
    val Play = icon("Play", "M8,5v14l11,-7z")
    val Stop = icon("Stop", "M6,6h12v12H6z")
    val Clock = icon("Clock", "M12,2a10,10 0,1 0,0 20,10 10,0 0,0 0,-20zM12,4a8,8 0,1 1,0 16,8 8,0 0,1 0,-16zM11,6h2v5.5l4,2.4 -1,1.7 -5,-3z")
    val Flame = icon("Flame", "M13,2c1,5 -2,6 -2,10 -1,0 -2,-2 -2,-4 -3,3 -5,5 -5,8a8,8 0,0 0,16 0c0,-5 -4,-9 -7,-14zM12,20c-2,0 -3,-1 -3,-3 0,-1 1,-3 3,-5 0,3 3,3 3,5 0,2 -1,3 -3,3z")
    val Star = icon("Star", "M12,2l3.1,6.6 7.2,1 -5.2,5.1 1.2,7.2L12,18.5 5.7,22l1.2,-7.2 -5.2,-5.2 7.2,-1z")
    val Check = icon("Check", "M9,16.2l-4.2,-4.2L3.4,13.4 9,19 21,7l-1.4,-1.4z")
    val Link = icon("Link", "M3,12a5,5 0,0 1,5 -5h3v2H8a3,3 0,0 0,0 6h3v2H8a5,5 0,0 1,-5 -5zM9,11h6v2H9zM13,7h3a5,5 0,0 1,0 10h-3v-2h3a3,3 0,0 0,0 -6h-3z")
    val Next = icon("Next", "M9,5l7,7 -7,7 -1.4,-1.4 5.6,-5.6 -5.6,-5.6z")
    val Previous = icon("Previous", "M15,5l1.4,1.4 -5.6,5.6 5.6,5.6L15,19l-7,-7z")
    val Send = icon("Send", "M3,3l19,9L3,21v-7l12,-2L3,10z")
}
