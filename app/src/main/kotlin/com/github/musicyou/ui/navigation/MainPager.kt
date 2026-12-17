package com.github.musicyou.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.github.musicyou.LocalPlayerServiceBinder
import com.github.musicyou.R
import com.github.musicyou.models.Playlist
import com.github.musicyou.ui.screens.home.HomePlaylists
import com.github.musicyou.ui.screens.home.LocalSongs
import com.github.musicyou.ui.screens.player.Player
import com.github.musicyou.ui.screens.settings.SettingsScreen
import com.github.musicyou.utils.DisposableListener
import kotlinx.coroutines.launch

/**
 * Menu utama rancangan kagesali: hanya Song, Now Playing, Playlist, Setting.
 * Pindah menu dengan geser kiri/kanan; tanpa judul aplikasi dan tanpa
 * batang navigasi.
 */
@Composable
fun MainPager(
    openSearch: () -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    onBuiltInPlaylist: (Int) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onGoToSettingsPage: (Int) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()
    val binder = LocalPlayerServiceBinder.current

    var currentMediaItem by remember {
        mutableStateOf<MediaItem?>(binder?.player?.currentMediaItem)
    }
    binder?.player?.DisposableListener {
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentMediaItem = mediaItem
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize()
    ) { page ->
        when (page) {
            0 -> LocalSongs(
                openSearch = openSearch,
                onSongClick = {
                    scope.launch { pagerState.animateScrollToPage(1) }
                }
            )

            1 -> Box(modifier = Modifier.fillMaxSize()) {
                if (currentMediaItem == null) {
                    Text(
                        text = stringResource(id = R.string.no_song_playing),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                } else {
                    Player(
                        onGoToAlbum = onGoToAlbum,
                        onGoToArtist = onGoToArtist
                    )
                }
            }

            2 -> HomePlaylists(
                openSearch = openSearch,
                openSettings = {
                    scope.launch { pagerState.animateScrollToPage(3) }
                },
                onBuiltInPlaylist = onBuiltInPlaylist,
                onPlaylistClick = onPlaylistClick
            )

            else -> SettingsScreen(
                pop = {
                    scope.launch { pagerState.animateScrollToPage(0) }
                },
                onGoToSettingsPage = onGoToSettingsPage
            )
        }
    }
}
