// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.android

import com.hongguo.api.service.Client
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** 排行榜（全部 / 漫剧 / 真人剧 / AI 剧）的当前选择。 */
data class ForkRankSelection(
    val rank: String = "all",
    val sub: String = "ranklist_hot_play_sc",
    val panel: String = "",
)

data class ForkRankPanelOption(val id: String, val label: String)
data class ForkRankPanel(val type: String, val label: String, val options: List<ForkRankPanelOption>)
data class ForkRankOption(
    val id: String,
    val label: String,
    val children: List<ForkRankOption> = emptyList(),
    val panels: List<ForkRankPanel> = emptyList(),
)

data class ForkRankPage(
    val cards: List<DramaCard>,
    val options: List<ForkRankOption>,
    val hasMore: Boolean,
    val nextOffset: Int,
    val sessionId: String,
)

data class ForkNewDramaPage(
    val cards: List<DramaCard>,
    val hasMore: Boolean,
    val nextOffset: Int,
    val sessionId: String,
)

/** 上新日历条目：已上映的带可播放 [card]，未上映的只有档期信息。 */
data class ForkCalendarItem(
    val key: String,
    val title: String,
    val cover: String,
    val summary: String,
    val tags: List<String>,
    val online: Boolean,
    val card: DramaCard?,
    val publishAtMs: Long,
    val publishText: String,
    val badge: String,
)

/** 未上映条目的上映时间文案，如“预计1月1日上线”；完全缺失时给出兜底。 */
fun ForkCalendarItem.releaseTimeLabel(nowMs: Long = System.currentTimeMillis()): String =
    releaseLabel(publishText, publishAtMs, nowMs).ifBlank { "上线时间待定" }

data class ForkCalendarPage(
    val dates: List<String>,
    val currentDate: String,
    val defaultDate: String,
    val items: List<ForkCalendarItem>,
    val hasMore: Boolean,
    val nextOffset: Int,
    val sessionId: String,
)

/** 解析 hongguo-tv（Go 版）排行榜 / 新剧 / 上新日历使用的官方接口数据。 */
internal object ForkCatalog {
    private val ID = Regex("[0-9]{1,30}")
    private const val RANK_CELL_ID = "7470092475068071998"
    private const val NEW_DRAMA_CELL_ID = "7431550523368554558"

    /** 与 fork 顶部榜单顺序一致的静态分类；子榜与筛选项以接口返回为准，失败时用内置兜底。 */
    val topOptions: List<Pair<String, String>> = listOf(
        "all" to "全部",
        "comic_series_rank" to "漫剧",
        "human" to "真人剧",
        "ai_playlet" to "AI剧",
    )

    private val fallbackAll = listOf(
        "ranklist_hot_sc" to "推荐榜", "ranklist_hot_play_sc" to "热播榜", "ranklist_prestige" to "臻果榜",
        "ranklist_new_rank_sc" to "新剧榜", "ranklist_hot_search_sc" to "热搜榜", "ranklist_chase_update" to "追更榜",
        "ranklist_must_watch" to "必看榜", "ranklist_followed" to "收藏榜",
    )
    private val fallbackComic = listOf(
        "comic_series_hot_rank" to "推荐榜", "comic_series_hot_play" to "热播榜", "comic_series_prestige" to "臻果榜",
        "comic_series_new_rank" to "新剧榜", "comic_series_hot_search" to "热搜榜",
    )
    private val fallbackHuman = listOf(
        "human_hot_sc" to "推荐榜", "human_hot_play" to "热播榜", "human_prestige" to "臻果榜",
        "human_new_rank" to "新剧榜", "human_hot_search" to "热搜榜", "human_must_watch" to "必看榜",
        "human_followed" to "收藏榜",
    )
    private val fallbackAi = listOf(
        "ai_playlet_hot_sc" to "推荐榜", "ai_playlet_hot_play" to "热播榜", "ai_playlet_prestige" to "臻果榜",
        "ai_playlet_new_rank" to "新剧榜", "ai_playlet_hot_search" to "热搜榜", "ai_playlet_must_watch" to "必看榜",
        "ai_playlet_followed" to "收藏榜",
    )

    fun fallbackChildren(rank: String): List<ForkRankOption> {
        val rows = when (rank) {
            "comic_series_rank" -> fallbackComic
            "human" -> fallbackHuman
            "ai_playlet" -> fallbackAi
            else -> fallbackAll
        }
        return rows.map { (id, label) -> ForkRankOption(id, label) }
    }

    fun defaultSub(rank: String, options: List<ForkRankOption>): String {
        val children = options.firstOrNull { it.id == rank }?.children?.takeIf { it.isNotEmpty() } ?: fallbackChildren(rank)
        return children.firstOrNull { it.id.contains("hot_play") }?.id ?: children.firstOrNull()?.id
            ?: if (rank == "all") "ranklist_hot_play_sc" else ""
    }

    fun rank(selection: ForkRankSelection, offset: Int, sessionId: String): ForkRankPage {
        val query = linkedMapOf<String, Any>(
            "tab_type" to if (offset == 0) "26" else "18",
            "client_req_type" to "2",
            "client_template" to "2",
            "background_selected_items" to "",
            "category_id" to "0",
            "limit" to "20",
            "cell_sub_id" to "0",
            "gender" to "2",
            "cell_id" to RANK_CELL_ID,
            "selected_items" to selection.rank,
            "sub_selected_items" to selection.sub,
            "panel_selected_items" to selection.panel,
            "offset" to offset,
            "session_id" to sessionId,
            "filter_ids" to "",
            "unlimited_selector_change_type" to "0",
        )
        val response = Client.api("GET", "/reading/bookapi/bookmall/cell/change/v", null, query, 1, Client.SIGN_LIST)
        return parseRank(JSONObject(response), offset)
    }

    fun newDrama(gender: Int, offset: Int, sessionId: String): ForkNewDramaPage {
        val query = linkedMapOf<String, Any>(
            "change_type" to "1",
            "selected_items" to "firstonlinetime_new",
            "client_req_type" to "1",
            "cell_id" to NEW_DRAMA_CELL_ID,
            "limit" to "20",
            "offset" to offset,
            "cell_gender" to gender.toString(),
            "session_id" to sessionId,
        )
        val response = Client.api("GET", "/reading/bookapi/bookmall/cell/change/v1/", null, query, 1, Client.SIGN_LIST)
        return parseNewDrama(JSONObject(response), offset)
    }

    fun calendar(date: String, offset: Int, sessionId: String): ForkCalendarPage {
        val query = linkedMapOf<String, Any>(
            "tab_type" to "5",
            "tab_style" to "2",
            "active_panel" to "6",
            "gender_type" to "2",
            "need_calendar_schema" to "true",
            "offset" to offset,
            "session_id" to sessionId,
        )
        if (date.isNotEmpty()) query["target_date"] = date
        val response = Client.api("GET", "/reading/user/subscribe/list/v1/", null, query, 1, Client.SIGN_LIST)
        return parseCalendar(JSONObject(response), offset)
    }

    internal fun parseRank(root: JSONObject, offset: Int = 0): ForkRankPage {
        if (root.optInt("code", -1) != 0) throw IOException("排行榜暂不可用")
        val data = root.optJSONObject("data") ?: throw IOException("排行榜数据缺失")
        val view = data.optJSONObject("cell_view") ?: throw IOException("排行榜数据缺失")
        val options = parseSelector(view.optJSONObject("cell_selector"))
        val cards = LinkedHashMap<String, DramaCard>()
        view.optJSONArray("cell_data").objects().forEach { cell ->
            val videos = ArrayList<JSONObject>()
            collectVideos(cell, videos)
            videos.forEach { video -> cardFromVideo(video)?.let { cards.putIfAbsent(it.id, it) } }
        }
        val nextOffset = data.optInt("next_offset", 0)
        val hasMore = data.optBoolean("has_more", false) && nextOffset > offset && cards.isNotEmpty()
        return ForkRankPage(
            cards = cards.values.toList(),
            options = options,
            hasMore = hasMore,
            nextOffset = if (nextOffset > offset) nextOffset else offset,
            sessionId = data.optString("session_id"),
        )
    }

    internal fun parseNewDrama(root: JSONObject, offset: Int = 0): ForkNewDramaPage {
        if (root.optInt("code", -1) != 0) throw IOException("新剧数据暂不可用")
        val data = root.optJSONObject("data") ?: throw IOException("新剧数据缺失")
        val view = data.optJSONObject("cell_view") ?: throw IOException("新剧数据缺失")
        val cards = view.optJSONArray("video_data").objects().mapNotNull { cardFromVideo(it) }.distinctBy { it.id }
        val nextOffset = data.optInt("next_offset", 0)
        val hasMore = data.optBoolean("has_more", false) && nextOffset > offset && cards.isNotEmpty()
        return ForkNewDramaPage(
            cards = cards,
            hasMore = hasMore,
            nextOffset = if (nextOffset > offset) nextOffset else offset,
            sessionId = data.optString("session_id"),
        )
    }

    internal fun parseCalendar(root: JSONObject, offset: Int = 0): ForkCalendarPage {
        if (root.optInt("code", -1) != 0) throw IOException("上新日历暂不可用")
        val data = root.optJSONObject("data") ?: throw IOException("上新日历数据缺失")
        val schema = data.optJSONObject("calendar_schema")
        val dates = schema?.optJSONArray("date_list").strings()
        val currentDate = schema?.optString("current_date").orEmpty()
        val defaultDate = schema?.optString("default_date").orEmpty().ifBlank { currentDate }
        val items = data.optJSONArray("subscribe_items").objects().mapNotNull(::calendarItem)
        val location = data.optJSONObject("calendar_loc_info")
        val nextOffset = data.optInt("next_offset", 0)
        val listedMore = data.optBoolean("has_more", false) || location?.optBoolean("down_has_more", false) == true
        val hasMore = listedMore && nextOffset > offset && items.isNotEmpty()
        return ForkCalendarPage(
            dates = dates,
            currentDate = currentDate,
            defaultDate = defaultDate,
            items = items,
            hasMore = hasMore,
            nextOffset = if (nextOffset > offset) nextOffset else offset,
            sessionId = data.optString("session_id"),
        )
    }

    private fun calendarItem(row: JSONObject): ForkCalendarItem? {
        val online = row.optBoolean("is_online", false)
        val publishAtMs = secondsToMs(row.optLong("schedule_publish_time", 0L).takeIf { it > 0 }
            ?: row.optLong("expected_publish_time", 0L))
        val badge = row.optJSONObject("tag_info")?.optString("text").orEmpty().trim()
        if (online) {
            val card = cardFromVideo(row.optJSONObject("subscribe_data") ?: return null) ?: return null
            return ForkCalendarItem(
                key = card.id,
                title = card.title,
                cover = card.cover,
                summary = card.summary,
                tags = subtitleTags(row.optJSONArray("sub_title_list")),
                online = true,
                card = card,
                publishAtMs = publishAtMs,
                publishText = "",
                badge = badge,
            )
        }
        val itemId = row.opt("item_id").plainString()
        val title = row.optString("name").trim().ifEmpty { return null }
        val tags = row.optJSONArray("categories").strings().ifEmpty { subtitleTags(row.optJSONArray("sub_title_list")) }
        return ForkCalendarItem(
            key = "upcoming-${itemId.ifEmpty { title.hashCode().toString() }}",
            title = title,
            cover = row.optString("cover"),
            summary = row.optString("item_desc").trim(),
            tags = tags,
            online = false,
            card = null,
            publishAtMs = publishAtMs,
            publishText = row.optString("sub_info").trim(),
            badge = badge,
        )
    }

    private fun cardFromVideo(video: JSONObject): DramaCard? {
        val id = video.optString("series_id").trim().ifEmpty { video.optString("series_id_str").trim() }
        if (!ID.matches(id)) return null
        val title = video.optString("title").trim().ifEmpty { video.optString("series_title").trim() }
        if (title.isEmpty()) return null
        val vid = video.optString("vid").trim().ifEmpty { video.optString("first_vid").trim() }
            .takeIf { ID.matches(it) }.orEmpty()
        val summary = firstNonBlank(
            video.optString("video_desc"),
            video.optString("abstract"),
            video.optString("intro"),
        )
        val cover = firstNonBlank(video.optString("cover"), video.optString("horiz_cover"))
        return DramaCard(
            id = id,
            title = title,
            cover = cover,
            episodeCount = video.optInt("episode_cnt", 0),
            summary = summary,
            firstEpisodeVid = vid,
            commentCount = video.optLong("comment_count", 0L),
            score = parseScore(video.opt("score")),
            studio = video.optString("copyright").trim(),
        )
    }

    private fun parseSelector(selector: JSONObject?): List<ForkRankOption> {
        val items = selector?.optJSONObject("outer_row")?.optJSONArray("items") ?: return emptyList()
        return items.objects().mapNotNull { item ->
            val id = item.optString("selector_item_id").trim()
            val label = item.optString("show_name").trim()
            if (id.isEmpty() || label.isEmpty() || id.startsWith("ranklist_celebrity")) return@mapNotNull null
            val children = parseChildren(item.optJSONObject("sub_cell_selector"))
            ForkRankOption(id, label, children, parsePanels(item.optJSONObject("panel_selector")))
        }
    }

    private fun parseChildren(selector: JSONObject?): List<ForkRankOption> {
        val items = selector?.optJSONObject("outer_row")?.optJSONArray("items") ?: return emptyList()
        return items.objects().mapNotNull { item ->
            val id = item.optString("selector_item_id").trim()
            val label = item.optString("show_name").trim()
            if (id.isEmpty() || label.isEmpty() || id == "ranklist_subscribe") return@mapNotNull null
            ForkRankOption(id, label, panels = parsePanels(item.optJSONObject("panel_selector")))
        }
    }

    private fun parsePanels(selector: JSONObject?): List<ForkRankPanel> {
        val rows = selector?.optJSONArray("inner_rows") ?: return emptyList()
        return rows.objects().mapNotNull { row ->
            val type = row.optString("type").trim()
            val label = row.optString("row_name").trim().ifEmpty { type }
            val options = row.optJSONArray("items").objects().mapNotNull { option ->
                val name = option.optString("show_name").trim()
                if (name.isEmpty()) null else ForkRankPanelOption(option.optString("selector_item_id").trim(), name)
            }
            if (options.isEmpty()) null else ForkRankPanel(type, label, options)
        }
    }

    private fun collectVideos(cell: JSONObject, out: MutableList<JSONObject>) {
        when (val videos = cell.opt("video_data")) {
            is JSONArray -> out.addAll(videos.objects())
            is JSONObject -> out += videos
        }
        cell.optJSONArray("cell_data").objects().forEach { collectVideos(it, out) }
    }

    private fun parseScore(value: Any?): Double? {
        val text = when (value) {
            null, JSONObject.NULL -> return null
            is Number -> return value.toDouble().takeIf { it > 0.0 && it <= 10.0 }
            else -> value.toString()
        }
        return Regex("[0-9]+(?:\\.[0-9]+)?").find(text)?.value?.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 10.0 }
    }

    private fun subtitleTags(rows: JSONArray?): List<String> =
        rows.objects().mapNotNull { it.optString("content").trim().ifEmpty { null } }
            .filterNot { it.contains("预约") }.distinct()

    private fun secondsToMs(seconds: Long): Long = when {
        seconds <= 0L -> 0L
        seconds > 10_000_000_000L -> seconds
        else -> seconds * 1000L
    }

    private fun firstNonBlank(vararg values: String): String = values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    private fun Any?.plainString(): String = when (this) {
        null, JSONObject.NULL -> ""
        else -> toString()
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            val value = opt(index)
            if (value == null || value == JSONObject.NULL) null else value.toString().trim().ifEmpty { null }
        }
    }
}
