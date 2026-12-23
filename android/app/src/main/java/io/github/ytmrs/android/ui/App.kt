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
import io.github.ytmrs.android.Page
import io.github.ytmrs.android.R
import io.github.ytmrs.android.Screen
import io.github.ytmrs.android.Tab

@Composable
fun App(vm: AppViewModel) {
    val player by vm.player.state.collectAsStateWithLifecycle()
    var showNow by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val top = vm.stack.lastOrNull()
    val page = vm.page

    // Later handlers win: the player first, then full-screen pages, then pushed pages.
    BackHandler(enabled = vm.stack.isNotEmpty()) { vm.pop() }
    BackHandler(enabled = page != null) { vm.page = null }
    BackHandler(enabled = showNow) { showNow = false }

    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            snackbar.showSnackbar(it)
            vm.notice = null
        }
    }

    val title = when {
        page == Page.ABOUT -> "About"
        page == Page.SETTINGS -> "Settings"
        page == Page.DOWNLOADS -> "Downloads"
        page == Page.IMPORT -> "Import a playlist"
        page == Page.LOGIN -> "Sign in"
        top is Screen.CollectionScreen -> top.title
        top is Screen.ArtistScreen -> top.title
        vm.tab == Tab.HOME -> "Home"
        vm.tab == Tab.SEARCH -> "Search"
        else -> "Library"
    }
    val canGoBack = page != null || top != null

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        if (canGoBack) {
                            IconButton(onClick = { if (page != null) vm.page = null else vm.pop() }) {
                                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.page = Page.SETTINGS }) {
                            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                        }
                    },
                )
            },
            bottomBar = {
                Column {
                    if (player.mediaId != null) {
                        MiniPlayer(player, onOpen = { showNow = true }, onToggle = { vm.player.togglePlay() })
                    }
                    val onTabs = page == null && top == null
                    NavigationBar {
                        NavigationBarItem(
                            selected = vm.tab == Tab.HOME && onTabs,
                            onClick = { vm.selectTab(Tab.HOME) },
                            icon = { Icon(painterResource(R.drawable.ic_home), contentDescription = null) },
                            label = { Text("Home") },
                        )
                        NavigationBarItem(
                            selected = vm.tab == Tab.SEARCH && onTabs,
                            onClick = { vm.selectTab(Tab.SEARCH) },
                            icon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                            label = { Text("Search") },
                        )
                        NavigationBarItem(
                            selected = vm.tab == Tab.LIBRARY && onTabs,
                            onClick = { vm.selectTab(Tab.LIBRARY) },
                            icon = { Icon(painterResource(R.drawable.ic_library), contentDescription = null) },
                            label = { Text("Library") },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when {
                    page == Page.ABOUT -> AboutScreen()
                    page == Page.SETTINGS -> SettingsScreen(vm)
                    page == Page.DOWNLOADS -> DownloadsScreen(vm, player.mediaId)
                    page == Page.IMPORT -> ImportScreen(vm)
                    page == Page.LOGIN ->
                        if (vm.signInBusy) LoadingBox() else LoginScreen(onCookies = { vm.onSignInCookies(it) }, onPastedCookies = { vm.signInWithPastedCookies(it) })
                    top is Screen.CollectionScreen -> CollectionScreen(vm, top, player.mediaId)
                    top is Screen.ArtistScreen -> ArtistScreen(vm, top, player.mediaId)
                    vm.tab == Tab.HOME -> HomeScreen(vm, player.mediaId)
                    vm.tab == Tab.SEARCH -> SearchScreen(vm, player.mediaId)
                    else -> LibraryScreen(vm, player.mediaId)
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

        // Asked to add songs to a playlist from anywhere in the app.
        vm.playlistPicker?.let { AddToPlaylistDialog(vm, it) }
    }
}
