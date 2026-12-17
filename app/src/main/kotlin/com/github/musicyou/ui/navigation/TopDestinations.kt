package com.github.musicyou.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.MusicNote
import com.github.musicyou.R

object TopDestinations {
    val list = listOf(
        TopDestination(
            route = Routes.Main,
            resourceId = R.string.songs,
            unselectedIcon = Icons.Outlined.MusicNote,
            selectedIcon = Icons.Filled.MusicNote
        )
    )

    val routes = list.map { it.route }
}
