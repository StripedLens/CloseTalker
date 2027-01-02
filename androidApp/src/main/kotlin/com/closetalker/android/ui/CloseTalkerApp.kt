package com.closetalker.android.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.closetalker.android.R
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.android.ui.theme.CloseTalkerTheme
import com.closetalker.core.onboarding.AppDestination

private enum class HomeTab(val label: String, @DrawableRes val icon: Int) {
    NEARBY("Nearby", R.drawable.ic_nearby),
    CHATS("Chats", R.drawable.ic_chats),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/** Full-screen pages that open over the tabs. An open chat is not one: the chat engine owns that. */
private enum class Page { SCANNER, MY_CODE, DIAGNOSTICS }

@Composable
fun CloseTalkerApp(state: AppUiState, actions: AppActions) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.NEARBY) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val onboarding = state.onboarding.destination == AppDestination.ONBOARDING

    CloseTalkerTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = CloseTalkerColors.Background) {
            BackHandler(enabled = page != null) { page = null }
            // A chat opened from a notification must not stay hidden behind another page.
            LaunchedEffect(state.chat.selectedPeerId) {
                if (state.chat.selectedPeerId != null) page = null
            }
            when {
                onboarding -> OnboardingScreen(state = state, actions = actions)

                page == Page.SCANNER -> ScannerScreen(
                    onCode = { raw ->
                        page = null
                        actions.openCode(raw)
                    },
                    onClose = { page = null },
                )

                page == Page.MY_CODE -> IdentityCardScreen(
                    state = state.onboarding,
                    onSaveName = actions::saveDisplayName,
                    onScan = { page = Page.SCANNER },
                    onReset = {
                        page = null
                        actions.resetIdentity()
                    },
                    onClose = { page = null },
                )

                page == Page.DIAGNOSTICS -> DiagnosticsScreen(state = state, onClose = { page = null })

                state.chat.selectedPeerId != null -> {
                    BackHandler(onBack = actions::closeChat)
                    ChatScreen(state = state, actions = actions, onScan = { page = Page.SCANNER })
                }

                else -> {
                    BackHandler(enabled = tab != HomeTab.NEARBY) { tab = HomeTab.NEARBY }
                    Home(
                        state = state,
                        actions = actions,
                        tab = tab,
                        onSelectTab = { tab = it },
                        onOpenPage = { page = it },
                    )
                }
            }

            if (!onboarding) {
                val prompt = state.invitePrompt
                if (prompt != null) {
                    InviteDialog(
                        prompt = prompt,
                        onAccept = {
                            page = null
                            actions.acceptInvite()
                        },
                        onDismiss = actions::dismissInvite,
                    )
                } else if (state.update.showAutoPromptDialog && page == null && state.chat.selectedPeerId == null) {
                    UpdatePromptDialog(
                        state = state.update,
                        onDownloadUpdate = actions::downloadUpdate,
                        onInstallUpdate = actions::installUpdate,
                        onDismiss = actions::dismissUpdatePrompt,
                    )
                }
            }
        }
    }
}

@Composable
private fun Home(
    state: AppUiState,
    actions: AppActions,
    tab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    onOpenPage: (Page) -> Unit,
) {
    Scaffold(
        containerColor = CloseTalkerColors.Background,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        topBar = { HomeTopBar(title = if (tab == HomeTab.NEARBY) "CloseTalker" else tab.label) },
        bottomBar = {
            HomeNavigation(
                selected = tab,
                unreadCount = state.chat.threads.sumOf { it.thread.unreadCount },
                onSelect = onSelectTab,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = CloseTalkerSizes.contentMaxWidth)
                    .fillMaxWidth()
                    .padding(CloseTalkerSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.lg),
            ) {
                when (tab) {
                    HomeTab.NEARBY -> NearbyScreen(
                        state = state,
                        actions = actions,
                        onScan = { onOpenPage(Page.SCANNER) },
                        onShowMyCode = { onOpenPage(Page.MY_CODE) },
                    )

                    HomeTab.CHATS -> ChatsScreen(snapshot = state.chat, onOpenChat = actions::openChat)

                    HomeTab.SETTINGS -> SettingsScreen(
                        state = state,
                        actions = actions,
                        onShowMyCode = { onOpenPage(Page.MY_CODE) },
                        onShowDiagnostics = { onOpenPage(Page.DIAGNOSTICS) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
            .heightIn(min = CloseTalkerSizes.topBar)
            .padding(horizontal = CloseTalkerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = CloseTalkerColors.OnSurface,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun HomeNavigation(selected: HomeTab, unreadCount: Int, onSelect: (HomeTab) -> Unit) {
    Surface(color = CloseTalkerColors.Surface) {
        Column {
            HorizontalDivider(color = CloseTalkerColors.Divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.bottomBarInsets)
                    .padding(vertical = CloseTalkerSpacing.sm),
            ) {
                HomeTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = tab == selected,
                        onClick = { onSelect(tab) },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (tab == HomeTab.CHATS && unreadCount > 0) {
                                        Badge { Text(unreadLabel(unreadCount)) }
                                    }
                                },
                            ) {
                                Icon(
                                    painterResource(tab.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(CloseTalkerSizes.icon),
                                )
                            }
                        },
                        label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = CloseTalkerColors.PrimaryContainer,
                            selectedIconColor = CloseTalkerColors.OnPrimaryContainer,
                            selectedTextColor = CloseTalkerColors.OnSurface,
                            unselectedIconColor = CloseTalkerColors.OnSurfaceMuted,
                            unselectedTextColor = CloseTalkerColors.OnSurfaceMuted,
                        ),
                    )
                }
            }
        }
    }
}

internal fun unreadLabel(count: Int): String = if (count > 99) "99+" else count.toString()
