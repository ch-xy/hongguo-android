// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.tv

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hongguo.account.AccountForegroundEffect
import com.hongguo.account.AccountSessionStatus
import com.hongguo.account.AccountViewModel
import com.hongguo.android.*
import com.hongguo.android.R
import kotlinx.coroutines.launch

class TvActivity : ComponentActivity() {
    private var pendingOpenReservations by mutableStateOf(false)
    internal var navigationMenuAction: (() -> Unit)? = null

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU && event.repeatCount == 0) {
            navigationMenuAction?.let {
                it()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ReservationReminder.ACTION_OPEN) pendingOpenReservations = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (TvMode.redirectFromTvIfNeeded(this)) return
        if (savedInstanceState == null && intent?.action == ReservationReminder.ACTION_OPEN) {
            pendingOpenReservations = true
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        setContent {
            val model: HongguoViewModel = viewModel()
            LaunchedEffect(pendingOpenReservations) {
                if (pendingOpenReservations) {
                    pendingOpenReservations = false
                    model.openReservations()
                }
            }
            HongguoTheme(AppThemeStyle.IMMERSIVE, dark = true, applyToWindow = false) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(TvPalette.Canvas)
                        .displayCutoutPadding()
                        .semantics { testTagsAsResourceId = true },
                ) {
                    TelevisionApp(this@TvActivity, model)
                }
            }
        }
    }
}

private val CollapsedRailWidth = 70.dp
private val ExpandedRailWidth = 192.dp

private data class Destination(
    val tab: AppTab,
    val label: String,
    val icon: ImageVector,
    val filledIcon: ImageVector = icon,
)

private val sections = listOf(
    Destination(AppTab.HOME, "首页", AppIcons.Home, AppIcons.HomeFilled),
    Destination(AppTab.FORK_RANK, "排行榜", AppIcons.Leaderboard, AppIcons.Leaderboard),
    Destination(AppTab.FORK_NEW_DRAMA, "新剧", AppIcons.Fire, AppIcons.Fire),
    Destination(AppTab.CATEGORY, "发现", AppIcons.Explore, AppIcons.ExploreFilled),
    Destination(AppTab.SEARCH, "搜索", AppIcons.Search, AppIcons.Search),
    Destination(AppTab.HISTORY, "片单", AppIcons.Bookmarks, AppIcons.Bookmarks),
    Destination(AppTab.MINE, "我的", AppIcons.Person, AppIcons.PersonFilled),
)

@Composable
private fun TelevisionApp(activity: TvActivity, model: HongguoViewModel) {
    val account: AccountViewModel = viewModel()
    val updateModel: UpdateViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val accountState by account.state.collectAsStateWithLifecycle()
    val updateState by updateModel.state.collectAsStateWithLifecycle()
    val signedIn = accountState.sessionStatus == AccountSessionStatus.LOGGED_IN
    LaunchedEffect(signedIn) { model.onAccountSession(signedIn) }
    AccountForegroundEffect(account, accountState.sessionStatus)
    LaunchedEffect(account, activity) {
        activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
            account.localMessages.collect { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() }
        }
    }

    val watching = state.selectedCard != null || state.playerOpen
    val pages = rememberSaveableStateHolder()

    if (watching) {
        BackHandler(enabled = true) {
            if (state.playerOpen) model.closePlayer() else model.closeDetail()
        }
        TvWatch(state, model, account)
    } else if (state.tab == AppTab.WATCH_STATS) {
        BackHandler(enabled = true) { model.closeWatchStats() }
        // Give all four directions to the calendar while it is open.
        WatchStatsScreen(model.watchStats, model::closeWatchStats, television = true)
    } else {
        val tab = state.tab
        val active = when (tab) {
            AppTab.RANK -> AppTab.CATEGORY
            AppTab.FAVORITES -> AppTab.HISTORY
            AppTab.ACCOUNT, AppTab.SETTINGS, AppTab.THEME_STYLE,
            AppTab.PLAY_HISTORY, AppTab.LOCAL_FAVORITES, AppTab.RESERVATIONS -> AppTab.MINE
            else -> tab
        }
        val isSubPage = tab in setOf(
            AppTab.RANK, AppTab.ACCOUNT, AppTab.SETTINGS, AppTab.THEME_STYLE,
            AppTab.PLAY_HISTORY, AppTab.LOCAL_FAVORITES, AppTab.RESERVATIONS,
        )
        val entry = remember(tab) { FocusRequester() }
        val contentGroup = remember(tab) { FocusRequester() }
        val railTargets = remember { sections.associate { it.tab to FocusRequester() } }
        var railExpanded by remember { mutableStateOf(false) }
        var railFocused by remember { mutableStateOf(false) }
        var lastExitBackAt by remember { mutableLongStateOf(0L) }
        val scope = rememberCoroutineScope()

        fun enterContent(): Boolean = runCatching { entry.requestFocus() }.getOrDefault(false) ||
            runCatching { contentGroup.requestFocus() }.getOrDefault(false)

        fun focusRail() {
            railExpanded = true
            scope.launch {
                repeat(3) {
                    withFrameNanos { }
                    if (runCatching { railTargets.getValue(active).requestFocus() }.getOrDefault(false)) return@launch
                }
            }
        }

        fun toggleRail() {
            if (railExpanded) {
                railExpanded = false
                enterContent()
            } else {
                focusRail()
            }
        }

        DisposableEffect(activity, tab) {
            val action = { toggleRail() }
            activity.navigationMenuAction = action
            onDispose { if (activity.navigationMenuAction === action) activity.navigationMenuAction = null }
        }

        // Unified TV Back hierarchy:
        // 1. Sub-pages return to their parent section.
        // 2. Top-level content focuses the collapsible rail first so users can switch tabs easily.
        // 3. Inside rail on non-home tab returns to Home.
        // 4. Inside rail on Home requires double-back within 2s to prevent accidental exit.
        BackHandler(enabled = true) {
            when {
                isSubPage -> when (tab) {
                    AppTab.RANK -> model.closeRank()
                    AppTab.ACCOUNT -> model.closeAccount()
                    AppTab.SETTINGS -> model.closeSettings()
                    AppTab.THEME_STYLE -> model.closeThemeStyle()
                    AppTab.PLAY_HISTORY, AppTab.LOCAL_FAVORITES, AppTab.RESERVATIONS -> model.closeMyLibrary()
                    else -> model.selectTab(AppTab.HOME)
                }
                !railFocused -> focusRail()
                active != AppTab.HOME -> {
                    model.selectTab(AppTab.HOME)
                    runCatching { railTargets.getValue(AppTab.HOME).requestFocus() }
                }
                else -> {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastExitBackAt < 2_000L) {
                        activity.finish()
                    } else {
                        lastExitBackAt = now
                        Toast.makeText(activity, "再按一次返回键退出有个果", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val railWidth by animateDpAsState(
            targetValue = if (railExpanded) ExpandedRailWidth else CollapsedRailWidth,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            label = "tvRailWidth",
        )

        Box(
            Modifier
                .fillMaxSize()
                .background(TvPalette.Canvas)
                .onPreviewKeyEvent { ev ->
                    if ((ev.key == Key.Menu || ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU) &&
                        ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
                        toggleRail()
                        true
                    } else false
                }
                .pointerInput(tab) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                toggleRail()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                },
        ) {
            // Content area keeps a stable start margin equal to the collapsed rail so expanding never reflows layout.
            pages.SaveableStateProvider(tab.name) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(start = CollapsedRailWidth)
                        .focusRequester(contentGroup)
                        .focusGroup()
                        .onPreviewKeyEvent { ev ->
                            if ((ev.key == Key.Menu || ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU) &&
                                ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
                                toggleRail()
                                true
                            } else false
                        },
                ) {
                    CompositionLocalProvider(
                        LocalRailFocused provides railFocused,
                    ) {
                        // The home page hides its bottom-right hint bar, so it can reclaim the
                        // vertical margins for the spotlight stage and the poster rail.
                        val homePage = tab == AppTab.HOME
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 24.dp,
                                    end = 28.dp,
                                    top = if (homePage) 10.dp else 20.dp,
                                    bottom = if (homePage) 12.dp else 34.dp,
                                ),
                        ) {
                            when (tab) {
                                AppTab.HOME, AppTab.CATEGORY, AppTab.SEARCH, AppTab.RANK,
                                AppTab.FORK_RANK, AppTab.FORK_NEW_DRAMA ->
                                    TvBrowse(state, model, entry)
                                else -> TvLibrary(
                                    state = state,
                                    model = model,
                                    account = account,
                                    updateState = updateState,
                                    updateModel = updateModel,
                                    onSwitchToPhone = { TvMode.switchToPhone(activity) },
                                    entryFocus = entry,
                                )
                            }
                        }
                    }
                }
            }

            // Breathing collapsible navigation rail overlaid cleanly over the left edge.
            Column(
                modifier = Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .zIndex(20f)
                    .background(
                        Brush.horizontalGradient(
                            0f to TvPalette.Rail.copy(alpha = 0.99f),
                            0.88f to TvPalette.Rail.copy(alpha = if (railExpanded) 0.97f else 0.94f),
                            1f to TvPalette.Rail.copy(alpha = if (railExpanded) 0.90f else 0.86f),
                        ),
                    )
                    .border(
                        width = 1.dp,
                        color = if (railExpanded) Color(0x22FFFFFF) else Color(0x10FFFFFF),
                    )
                    .padding(horizontal = 10.dp, vertical = 24.dp)
                    .onFocusChanged {
                        val wasFocused = railFocused
                        railFocused = it.hasFocus
                        if (wasFocused && !it.hasFocus) railExpanded = false
                    }
                    .focusGroup()
                    .onPreviewKeyEvent { ev ->
                        if ((ev.key == Key.Menu || ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU) &&
                            ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
                            toggleRail()
                            true
                        } else false
                    }
                    .testTag("tv_nav_rail"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Image(painterResource(R.drawable.ic_logo), null, Modifier.size(34.dp))
                    AnimatedVisibility(
                        visible = railExpanded,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(100)),
                    ) {
                        Column {
                            Text("有个果", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text("电视版", color = TvPalette.Muted, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }
                }

                sections.forEach { dest ->
                    val isCurrent = active == dest.tab
                    val open = {
                        railExpanded = false
                        if (tab != dest.tab) model.selectTab(dest.tab)
                        else enterContent()
                        Unit
                    }
                    var itemFocused by remember { mutableStateOf(false) }
                    val itemScale by animateFloatAsState(if (itemFocused) 1.04f else 1f, TvFocusSpring, label = "railItemScale")
                    val itemBg by animateColorAsState(
                        when {
                            itemFocused -> TvPalette.FocusRing
                            isCurrent -> TvPalette.Accent.copy(alpha = 0.24f)
                            else -> Color.Transparent
                        },
                        tween(120),
                        label = "railItemBg",
                    )
                    val itemInk = when {
                        itemFocused -> TvPalette.FocusInk
                        isCurrent -> TvPalette.Peach
                        else -> TvPalette.Muted
                    }
                    val shape = RoundedCornerShape(10.dp)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        // Active tab accent bar on the far left edge
                        if (isCurrent && !itemFocused) {
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .offset(x = (-10).dp)
                                    .width(3.5.dp)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                                    .background(TvPalette.Accent),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { scaleX = itemScale; scaleY = itemScale }
                                .focusProperties { canFocus = railExpanded }
                                .focusRequester(railTargets.getValue(dest.tab))
                                .onFocusChanged { itemFocused = it.isFocused }
                                .onPreviewKeyEvent {
                                    if (it.key != Key.DirectionRight) false
                                    else {
                                        if (it.type == KeyEventType.KeyDown) open()
                                        true
                                    }
                                }
                                .clip(shape)
                                .background(itemBg)
                                .clickable(role = Role.Button, onClick = open)
                                .padding(horizontal = 14.dp)
                                .testTag("tv_nav_${dest.tab.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = if (isCurrent) dest.filledIcon else dest.icon,
                                contentDescription = dest.label,
                                modifier = Modifier.size(20.dp),
                                tint = itemInk,
                            )
                            AnimatedVisibility(
                                visible = railExpanded,
                                enter = fadeIn(tween(150)),
                                exit = fadeOut(tween(90)),
                            ) {
                                Text(
                                    text = dest.label,
                                    color = itemInk,
                                    fontSize = 15.5.sp,
                                    fontWeight = if (itemFocused || isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Contextual remote hints at bottom-right (the home page merges its hints into the poster rail header)
            val hintsRemoved = tab in setOf(AppTab.FORK_RANK, AppTab.FORK_NEW_DRAMA, AppTab.CATEGORY, AppTab.SEARCH)
            val hintText: String? = when {
                hintsRemoved -> null
                railExpanded -> "↑/↓ 切换栏目 · OK 选中并收起 · 返回 退出"
                tab == AppTab.HOME -> null
                isSubPage -> "方向键 浏览 · OK 确认 · 返回 上一级"
                else -> "方向键 浏览 · OK 确认 · 菜单键 侧栏"
            }
            if (hintText != null) TvKeyHintsBar(hintText, Modifier.align(Alignment.BottomEnd))

            LaunchedEffect(tab) {
                withFrameNanos { }
                railExpanded = false
                if (!enterContent()) focusRail()
            }
        }
    }

    TvUpdateDialog(updateState, updateModel, activity)
    TvReservationResultDialog(accountState.reservationResult, account::consumeReservationResult)
    TvFavoriteRemovalDialog(
        accountState.favoriteRemovalIssue,
        account::hideFavoriteLocally,
        account::recheckFavoriteRemoval,
        account::dismissFavoriteRemoval,
    )
}

@Composable
private fun TvReservationResultDialog(
    result: com.hongguo.account.ReservationResult?,
    onDismiss: (com.hongguo.account.ReservationResult) -> Unit,
) {
    result ?: return
    TvConfirmDialog(
        title = "预约结果",
        message = "《${result.title}》\n\n${result.message}",
        confirmLabel = "知道了",
        onConfirm = { onDismiss(result) },
        onDismiss = { onDismiss(result) },
        dismissLabel = "关闭",
        modifier = Modifier.testTag("reservation_result"),
        confirmTag = "reservation_result_dismiss",
    )
}

@Composable
private fun TvFavoriteRemovalDialog(
    issue: com.hongguo.account.FavoriteRemovalIssue?,
    onHide: (com.hongguo.account.FavoriteRemovalIssue) -> Unit,
    onRecheck: (com.hongguo.account.FavoriteRemovalIssue) -> Unit,
    onDismiss: (com.hongguo.account.FavoriteRemovalIssue) -> Unit,
) {
    issue ?: return
    TvConfirmDialog(
        title = "收藏仍在列表中",
        message = "《${issue.title}》\n${issue.message}\n\n你可以只在本机为当前账号隐藏此剧，不影响云端收藏。重新收藏即可恢复。",
        confirmLabel = "仅从本机移除",
        onConfirm = { onHide(issue) },
        onDismiss = { onDismiss(issue) },
        dismissLabel = "取消",
        confirmDanger = true,
        extraLabel = "核对云端",
        onExtra = { onRecheck(issue) },
        modifier = Modifier.testTag("favorite_removal_dialog"),
        confirmTag = "favorite_removal_hide",
        dismissTag = "favorite_removal_dismiss",
        extraTag = "favorite_removal_recheck",
    )
}
