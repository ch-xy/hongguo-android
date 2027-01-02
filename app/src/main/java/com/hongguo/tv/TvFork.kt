// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hongguo.android.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** TV 排行榜：数据与分类来自 hongguo-tv 使用的红果榜单接口；预约榜已按需求移除。 */
@Composable
internal fun ForkRanking(
    state: HongguoUiState,
    model: HongguoViewModel,
    entry: FocusRequester,
    @Suppress("UNUSED_PARAMETER") focusRail: (() -> Unit)? = null,
) {
    val rank = state.forkRank
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var restoreFilter by rememberSaveable { mutableStateOf(false) }
    val filterFocus = remember { FocusRequester() }
    val selectedTabFocus = remember { FocusRequester() }
    val selectedSubFocus = remember { FocusRequester() }
    var focusedSubId by remember { mutableStateOf<String?>(null) }
    val dramaFocus = remember { DramaFocusTracker() }
    LaunchedEffect(Unit) { model.ensureForkRank() }

    val topOptions = remember(rank.options) {
        ForkCatalog.topOptions.map { (id, label) ->
            val remote = rank.options.firstOrNull { it.id == id }?.children.orEmpty()
            ForkRankOption(id, label, children = remote.ifEmpty { ForkCatalog.fallbackChildren(id) })
        }
    }
    val activeTop = topOptions.firstOrNull { it.id == rank.selection.rank } ?: topOptions.first()
    val subOptions = activeTop.children
    val activeSub = subOptions.firstOrNull { it.id == rank.selection.sub }
    val panels = activeSub?.panels.orEmpty()
    val panelLabel = remember(panels, rank.selection.panel) {
        if (rank.selection.panel.isEmpty()) null else panels.firstNotNullOfOrNull { group ->
            group.options.firstOrNull { it.id == rank.selection.panel && it.id.isNotEmpty() }
                ?.let { "${group.label}：${it.label}" }
        }
    }

    BackHandler(enabled = dramaFocus.hasDramaFocused || focusedSubId != null) {
        if (dramaFocus.hasDramaFocused && runCatching { selectedSubFocus.requestFocus() }.getOrDefault(false)) {
            return@BackHandler
        }
        runCatching { selectedTabFocus.requestFocus() }
    }
    CompositionLocalProvider(LocalDramaFocusTracker provides dramaFocus) {
    Column(
        modifier = Modifier.fillMaxSize().testTag("tv_fork_rank"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvPageTitle("排行榜")
            Spacer(Modifier.width(4.dp))
            topOptions.forEachIndexed { idx, option ->
                val selected = option.id == activeTop.id
                TvChip(
                    label = option.label,
                    selected = selected,
                    onClick = { model.selectForkRankCategory(option.id) },
                    modifier = Modifier
                        .then(if (selected) Modifier.focusRequester(entry).focusRequester(selectedTabFocus) else Modifier),
                )
            }
            Spacer(Modifier.weight(1f))
            if (panels.isNotEmpty()) {
                TvButton(
                    label = if (panelLabel != null) "筛选 (1)" else "筛选",
                    onClick = { filtersOpen = true },
                    modifier = Modifier.focusRequester(filterFocus).testTag("tv_fork_rank_filter"),
                    selected = panelLabel != null,
                    icon = AppIcons.Tune,
                    compact = true,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            subOptions.forEach { sub ->
                val selected = sub.id == rank.selection.sub
                TvChip(
                    label = sub.label,
                    selected = selected,
                    onClick = { model.selectForkRankBoard(sub.id) },
                    modifier = Modifier
                        .then(if (selected) Modifier.focusRequester(selectedSubFocus) else Modifier)
                        .onFocusChanged { state ->
                            if (state.isFocused) focusedSubId = sub.id
                            else if (focusedSubId == sub.id) focusedSubId = null
                        },
                )
            }
        }

        if (panelLabel != null) {
            Text(
                text = "当前筛选：$panelLabel",
                color = TvPalette.Peach,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        key(rank.selection.rank, rank.selection.sub, rank.selection.panel) {
            val ranks = remember(rank.cards) { rank.cards.mapIndexed { index, card -> card.id to index + 1 }.toMap() }
            TvCatalogGrid(
                cards = rank.cards,
                open = model::openDrama,
                loading = rank.loading,
                error = rank.error,
                retry = model::reloadForkRank,
                hasMore = rank.hasMore,
                more = model::loadMoreForkRank,
                empty = "暂无榜单内容",
                ranks = ranks,
            )
        }
    }
    }

    if (filtersOpen) {
        TvSideSheet(
            title = "榜单筛选",
            onDismiss = { filtersOpen = false; restoreFilter = true },
            widthFraction = 0.50f,
            subtitle = "${activeSub?.label.orEmpty()} · 选择后立即生效",
        ) {
            Column(
                modifier = Modifier.fillMaxSize().testTag("tv_fork_rank_filters"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(
                        label = "默认排序",
                        onClick = { model.selectForkRankPanel(""); filtersOpen = false; restoreFilter = true },
                        selected = rank.selection.panel.isEmpty(),
                        compact = true,
                    )
                    TvButton(
                        label = "关闭",
                        onClick = { filtersOpen = false; restoreFilter = true },
                        compact = true,
                    )
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    itemsIndexed(panels, key = { index, group -> "${group.type}-$index" }) { _, group ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(group.label, color = TvPalette.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 3.dp, horizontal = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                group.options.forEach { option ->
                                    val value = option.id
                                    TvChip(
                                        label = option.label.ifBlank { "全部" },
                                        selected = rank.selection.panel == value,
                                        onClick = {
                                            model.selectForkRankPanel(value)
                                            filtersOpen = false
                                            restoreFilter = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(filtersOpen) {
        if (!filtersOpen && restoreFilter) {
            withFrameNanos { }
            runCatching { filterFocus.requestFocus() }
            restoreFilter = false
        }
    }
}

private enum class ForkNewTab(val label: String) { RECOMMEND("新剧推荐"), CALENDAR("上新日历") }

/** Per-date scroll positions for the release calendar, stored in arrays indexed by date tab. */
private class CalendarScrollMemory {
    var positions: IntArray = IntArray(0)
    var offsets: IntArray = IntArray(0)

    fun ensureSize(size: Int) {
        if (size > positions.size) {
            positions = positions.copyOf(size)
            offsets = offsets.copyOf(size)
        }
    }

    fun save(dateIndex: Int, index: Int, offset: Int) {
        if (dateIndex < 0) return
        ensureSize(dateIndex + 1)
        positions[dateIndex] = index.coerceAtLeast(0)
        offsets[dateIndex] = offset.coerceAtLeast(0)
    }

    fun indexAt(dateIndex: Int): Int = positions.getOrElse(dateIndex) { 0 }.coerceAtLeast(0)
    fun offsetAt(dateIndex: Int): Int = offsets.getOrElse(dateIndex) { 0 }.coerceAtLeast(0)
}

private val CalendarScrollMemorySaver: Saver<CalendarScrollMemory, Any> =
    listSaver<CalendarScrollMemory, Int>(
        save = { memory -> memory.positions.toList() + memory.offsets.toList() },
        restore = { values ->
            val half = values.size / 2
            CalendarScrollMemory().apply {
                positions = values.take(half).toIntArray()
                offsets = values.drop(half).toIntArray()
            }
        },
    )

/** TV 新剧：新剧推荐 + 上新日历；不提供任何预约按钮，未上映条目点击给出上映时间提示。 */
@Composable
internal fun ForkNewDrama(
    state: HongguoUiState,
    model: HongguoViewModel,
    entry: FocusRequester,
    @Suppress("UNUSED_PARAMETER") focusRail: (() -> Unit)? = null,
) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = ForkNewTab.entries[tabIndex.coerceIn(0, ForkNewTab.entries.lastIndex)]
    var notice by remember { mutableStateOf<ForkCalendarItem?>(null) }
    val selectedTabFocus = remember { FocusRequester() }
    val dramaFocus = remember { DramaFocusTracker() }
    val calendarScroll = rememberSaveable(saver = CalendarScrollMemorySaver) { CalendarScrollMemory() }
    LaunchedEffect(Unit) { model.ensureForkNewDrama() }
    LaunchedEffect(tab) {
        if (tab == ForkNewTab.CALENDAR) model.ensureForkCalendar()
    }
    LaunchedEffect(tab, state.forkCalendar.dates.size) {
        if (tab == ForkNewTab.CALENDAR) {
            val slots = maxOf(
                state.forkCalendar.dates.size,
                if (state.forkCalendar.selectedDate.isNotEmpty()) 1 else 0,
            )
            calendarScroll.ensureSize(slots)
        }
    }

    DramaBackToTabHandler(dramaFocus, enabled = tab == ForkNewTab.RECOMMEND) {
        runCatching { selectedTabFocus.requestFocus() }
    }
    CompositionLocalProvider(LocalDramaFocusTracker provides dramaFocus) {
    Column(
        modifier = Modifier.fillMaxSize().testTag("tv_fork_new"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvPageTitle("新剧")
            Spacer(Modifier.width(4.dp))
            ForkNewTab.entries.forEachIndexed { idx, item ->
                val selected = tab == item
                TvChip(
                    label = item.label,
                    selected = selected,
                    onClick = { tabIndex = idx },
                    modifier = Modifier
                        .then(if (selected) Modifier.focusRequester(entry).focusRequester(selectedTabFocus) else Modifier),
                )
            }
            if (tab == ForkNewTab.RECOMMEND) {
                Spacer(Modifier.width(10.dp))
                val genders = listOf(2 to "全部", 1 to "男频", 0 to "女频")
                genders.forEach { (value, label) ->
                    TvChip(
                        label = label,
                        selected = state.forkNewDrama.gender == value,
                        onClick = { model.selectForkNewGender(value) },
                    )
                }
            }
        }

        when (tab) {
            ForkNewTab.RECOMMEND -> {
                val feed = state.forkNewDrama
                key(feed.gender) {
                    TvCatalogGrid(
                        cards = feed.cards,
                        open = model::openDrama,
                        loading = feed.loading,
                        error = feed.error,
                        retry = model::reloadForkNewDrama,
                        hasMore = feed.hasMore,
                        more = model::loadMoreForkNewDrama,
                        empty = "暂无新剧内容",
                    )
                }
            }
            ForkNewTab.CALENDAR -> ForkCalendarBoard(
                state = state.forkCalendar,
                model = model,
                dramaFocus = dramaFocus,
                scrollMemory = calendarScroll,
                onBackToTopTab = { runCatching { selectedTabFocus.requestFocus() } },
                onUpcoming = { notice = it },
            )
        }
    }
    }

    notice?.let { item ->
        TvConfirmDialog(
            title = "尚未上映",
            message = "《${item.title}》还未上映，上映时间：${item.releaseTimeLabel()}",
            confirmLabel = "知道了",
            onConfirm = { notice = null },
            onDismiss = { notice = null },
            dismissLabel = "关闭",
            modifier = Modifier.testTag("tv_fork_upcoming_dialog"),
            confirmTag = "tv_fork_upcoming_ok",
        )
    }
}

@Composable
private fun ForkCalendarBoard(
    state: ForkCalendarState,
    model: HongguoViewModel,
    dramaFocus: DramaFocusTracker,
    scrollMemory: CalendarScrollMemory,
    onBackToTopTab: () -> Unit,
    onUpcoming: (ForkCalendarItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val selectedDateFocus = remember { FocusRequester() }
    var focusedDate by remember { mutableStateOf<String?>(null) }
    var restoredDate by remember { mutableStateOf<String?>(null) }
    val dates = remember(state.dates, state.selectedDate) {
        state.dates.ifEmpty { listOfNotNull(state.selectedDate.takeIf { it.isNotEmpty() }) }
    }

    BackHandler(enabled = dramaFocus.hasDramaFocused || focusedDate != null) {
        if (dramaFocus.hasDramaFocused && runCatching { selectedDateFocus.requestFocus() }.getOrDefault(false)) {
            return@BackHandler
        }
        onBackToTopTab()
    }

    // Restore each date tab's own scroll position once its items are ready; unvisited dates start at top.
    LaunchedEffect(state.selectedDate, state.loaded, state.items.size, dates.size) {
        val slots = maxOf(dates.size, if (state.selectedDate.isNotEmpty()) 1 else 0)
        scrollMemory.ensureSize(slots)
        val date = state.selectedDate
        if (restoredDate == date) return@LaunchedEffect
        val dateIndex = dates.indexOf(date).coerceAtLeast(0)
        val targetIndex = scrollMemory.indexAt(dateIndex)
        val targetOffset = scrollMemory.offsetAt(dateIndex)
        if (targetIndex <= 0) {
            runCatching { listState.scrollToItem(0, 0) }
            if (state.loaded) restoredDate = date
            return@LaunchedEffect
        }
        if (!state.loaded) {
            // Clear the previous date's position immediately while the new date is loading.
            runCatching { listState.scrollToItem(0, 0) }
            return@LaunchedEffect
        }
        if (state.items.isEmpty()) {
            runCatching { listState.scrollToItem(0, 0) }
            restoredDate = date
            return@LaunchedEffect
        }
        val safeIndex = targetIndex.coerceAtMost(state.items.lastIndex)
        runCatching {
            listState.scrollToItem(safeIndex, if (safeIndex == targetIndex) targetOffset else 0)
        }
        restoredDate = date
    }

    // Persist the current date's scroll position as the user moves through its list.
    LaunchedEffect(listState, state.selectedDate, state.loaded, dates.size) {
        val date = state.selectedDate
        if (!state.loaded || date.isEmpty()) return@LaunchedEffect
        val dateIndex = dates.indexOf(date)
        if (dateIndex < 0) return@LaunchedEffect
        scrollMemory.ensureSize(dateIndex + 1)
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (restoredDate == date && state.selectedDate == date) {
                    scrollMemory.save(dateIndex, index, offset)
                }
            }
    }

    LaunchedEffect(listState, state.items.size, state.hasMore, state.loading, state.error) {
        if (!state.hasMore || state.loading || state.error != null || state.items.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { lastVisible ->
                if (lastVisible >= state.items.lastIndex - 2) model.loadMoreForkCalendar()
            }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dates.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dates.forEachIndexed { idx, date ->
                    val selected = date == state.selectedDate
                    TvChip(
                        label = calendarDateLabel(date, state.currentDate),
                        selected = selected,
                        onClick = {
                            val currentIndex = dates.indexOf(state.selectedDate)
                            scrollMemory.save(
                                currentIndex,
                                listState.firstVisibleItemIndex,
                                listState.firstVisibleItemScrollOffset,
                            )
                            model.selectForkCalendarDate(date)
                        },
                        modifier = Modifier
                            .then(if (selected) Modifier.focusRequester(selectedDateFocus) else Modifier)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) focusedDate = date
                                else if (focusedDate == date) focusedDate = null
                            },
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("tv_fork_calendar"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        ) {
            itemsIndexed(state.items, key = { _, item -> item.key }) { index, item ->
                ForkCalendarRow(
                    item = item,
                    onClick = {
                        val card = item.card
                        if (item.online && card != null) model.openDrama(card) else onUpcoming(item)
                    },
                )
            }
            item(key = "footer") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when {
                        state.loading -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = TvPalette.Peach)
                            Text("正在加载上新日历…", color = TvPalette.Muted, fontSize = 14.sp)
                        }
                        state.error != null -> {
                            Text(state.error, color = TvPalette.DangerInk, fontSize = 14.sp)
                            TvButton("重试", model::reloadForkCalendar, primary = true, compact = true)
                        }
                        state.items.isEmpty() -> Text("这一天暂无上新安排", color = TvPalette.Muted, fontSize = 15.sp)
                        state.hasMore -> TvButton("加载更多", model::loadMoreForkCalendar, compact = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun ForkCalendarRow(
    item: ForkCalendarItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val (dramaTracker, dramaToken) = rememberDramaFocusToken()
    val shape = RoundedCornerShape(12.dp)
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, TvFocusSpring, label = "tvCalRowScale")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged {
                focused = it.isFocused
                dramaTracker?.update(dramaToken, it.isFocused)
            }
            .clip(shape)
            .background(if (focused) TvPalette.SurfaceInteractive else TvPalette.Surface)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvPalette.FocusRing else TvPalette.Line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(8.dp)
            .testTag("tv_fork_calendar_${item.key}"),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(72.dp)
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(8.dp))
                .background(TvPalette.SurfaceElevated),
        ) {
            AsyncImage(
                model = item.cover,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (item.badge.isNotBlank()) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC141218))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(item.badge, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = item.title,
                color = if (focused) Color.White else TvPalette.Ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (item.online) {
                    add("已上线")
                    item.card?.let { card ->
                        if (card.episodeCount > 0) add("全 ${card.episodeCount} 集")
                        card.score?.let { add("$it 分") }
                    }
                } else {
                    add("待上线")
                    add(item.releaseTimeLabel())
                }
                if (item.tags.isNotEmpty()) add(item.tags.take(3).joinToString(" · "))
            }.joinToString(" · ")
            Text(
                text = meta,
                color = if (focused) TvPalette.Peach else TvPalette.Muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.summary.isNotBlank()) {
                Text(
                    text = item.summary,
                    color = Color(0xFFD5CDD0),
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (item.online) TvPalette.AccentSoft else Color(0x18FFFFFF))
                .border(1.dp, if (item.online) TvPalette.Peach.copy(alpha = 0.36f) else TvPalette.Line, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (item.online) "可播放" else "待上映",
                color = if (item.online) TvPalette.Peach else TvPalette.Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

private fun calendarDateLabel(date: String, currentDate: String): String {
    val parsed = runCatching { LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() ?: return date
    val base = "${parsed.monthValue}/${parsed.dayOfMonth}"
    return if (date == currentDate) "$base 今天" else "$base 周${"一二三四五六日"[parsed.dayOfWeek.value - 1]}"
}
