package io.github.ytmrs.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.R
import io.github.ytmrs.android.Screen
import io.github.ytmrs.android.Tab

@Composable
fun App(vm: AppViewModel) {
    val player by vm.player.state.collectAsStateWithLifecycle()
    var showNow by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val top = vm.stack.lastOrNull()

    // Later handlers win: the player first, then the About page, then pushed pages.
    BackHandler(enabled = vm.stack.isNotEmpty()) { vm.pop() }
    BackHandler(enabled = vm.showAbout) { vm.showAbout = false }
    BackHandler(enabled = showNow) { showNow = false }

    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            snackbar.showSnackbar(it)
            vm.notice = null
        }
    }

    val title = when {
        vm.showAbout -> "About"
        top is Screen.CollectionScreen -> top.title
        top is Screen.ArtistScreen -> top.title
        vm.tab == Tab.HOME -> "Home"
        else -> "Search"
    }
    val canGoBack = vm.showAbout || top != null

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        if (canGoBack) {
                            IconButton(onClick = { if (vm.showAbout) vm.showAbout = false else vm.pop() }) {
                                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.showAbout = true }) {
                            Icon(painterResource(R.drawable.ic_info), contentDescription = "About and credits")
                        }
                    },
                )
            },
            bottomBar = {
                Column {
                    if (player.mediaId != null) {
                        MiniPlayer(player, onOpen = { showNow = true }, onToggle = { vm.player.togglePlay() })
                    }
                    NavigationBar {
                        NavigationBarItem(
                            selected = vm.tab == Tab.HOME && top == null && !vm.showAbout,
                            onClick = { vm.selectTab(Tab.HOME) },
                            icon = { Icon(painterResource(R.drawable.ic_home), contentDescription = null) },
                            label = { Text("Home") },
                        )
                        NavigationBarItem(
                            selected = vm.tab == Tab.SEARCH && top == null && !vm.showAbout,
                            onClick = { vm.selectTab(Tab.SEARCH) },
                            icon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                            label = { Text("Search") },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when {
                    vm.showAbout -> AboutScreen()
                    top is Screen.CollectionScreen -> CollectionScreen(vm, top, player.mediaId)
                    top is Screen.ArtistScreen -> ArtistScreen(vm, top, player.mediaId)
                    vm.tab == Tab.HOME -> HomeScreen(vm, player.mediaId)
                    else -> SearchScreen(vm, player.mediaId)
                }
            }
        }

        AnimatedVisibility(
            visible = showNow,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
        ) {
            NowPlayingScreen(vm, player, onClose = { showNow = false })
        }
    }
}
