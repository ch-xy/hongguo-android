package com.hongguo.android

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkCatalogTest {
    private fun video(seriesId: String = "7724346383913716798") = JSONObject(
        """{
            "series_id": "$seriesId", "vid": "7724348086809529368", "title": "觉醒伪神",
            "cover": "https://example.com/cover.jpg", "episode_cnt": 200, "score": "8.4",
            "video_desc": "一段简介", "copyright": "版权方",
            "sub_title_list": [{"content": "15.3万人预约"}, {"content": "都市"}, {"content": "都市脑洞"}],
            "categories": ["都市", "都市脑洞"]
        }"""
    )

    @Test fun rankParsesSelectorCardsAndFiltersReservationBoard() {
        val allItems = JSONArray()
            .put(JSONObject(
                """{"selector_item_id":"all","show_name":"全部","is_selected":true,
                    "sub_cell_selector":{"outer_row":{"items":[
                        {"selector_item_id":"ranklist_hot_play_sc","show_name":"热播榜","is_selected":true},
                        {"selector_item_id":"ranklist_subscribe","show_name":"预约榜"},
                        {"selector_item_id":"ranklist_new_rank_sc","show_name":"新剧榜",
                         "panel_selector":{"inner_rows":[{"type":"other","row_name":"综合","items":[
                            {"selector_item_id":"","show_name":"总榜"},
                            {"selector_item_id":"gender_female","show_name":"女频"}]}]}}
                    ]}}}"""
            ))
            .put(JSONObject("""{"selector_item_id":"human","show_name":"真人剧"}"""))
        val selector = JSONObject().put("outer_row", JSONObject().put("items", allItems))
        val view = JSONObject().put("cell_selector", selector).put("cell_data", JSONArray().put(
            JSONObject().put("video_data", JSONArray().put(video()))
                .put("ugc_user_data", JSONArray().put(JSONObject().put("user_info", JSONObject())))
        ))
        val root = JSONObject().put("code", 0).put("data", JSONObject().put("cell_view", view)
            .put("has_more", true).put("next_offset", 10).put("session_id", "session-1"))

        val page = ForkCatalog.parseRank(root)

        assertEquals(2, page.options.size)
        assertEquals(listOf("ranklist_hot_play_sc", "ranklist_new_rank_sc"), page.options[0].children.map { it.id })
        assertTrue(page.options[0].children.none { it.id == "ranklist_subscribe" })
        val newRank = page.options[0].children.first { it.id == "ranklist_new_rank_sc" }
        assertEquals(listOf("other"), newRank.panels.map { it.type })
        assertEquals(listOf("", "gender_female"), newRank.panels[0].options.map { it.id })
        assertEquals(1, page.cards.size)
        assertEquals("7724346383913716798", page.cards[0].id)
        assertEquals("觉醒伪神", page.cards[0].title)
        assertEquals("一段简介", page.cards[0].summary)
        assertEquals("7724348086809529368", page.cards[0].firstEpisodeVid)
        assertEquals(8.4, page.cards[0].score!!, 0.0001)
        assertEquals(200, page.cards[0].episodeCount)
        assertTrue(page.hasMore)
        assertEquals(10, page.nextOffset)
        assertEquals("session-1", page.sessionId)
    }

    @Test fun rankStopsPagingWhenCursorDoesNotAdvance() {
        val root = JSONObject().put("code", 0).put("data", JSONObject().put("cell_view",
            JSONObject().put("cell_data", JSONArray().put(JSONObject().put("video_data", JSONArray().put(video())))
            )).put("has_more", true).put("next_offset", 0).put("session_id", "s"))
        val page = ForkCatalog.parseRank(root, offset = 0)
        assertFalse(page.hasMore)
    }

    @Test fun rankRejectsFailedEnvelope() {
        assertThrows(IOException::class.java) { ForkCatalog.parseRank(JSONObject().put("code", 400)) }
    }

    @Test fun newDramaParsesCardsAndCursor() {
        val root = JSONObject().put("code", 0).put("data", JSONObject()
            .put("cell_view", JSONObject().put("video_data", JSONArray().put(video()).put(video("7724254646578973758"))))
            .put("has_more", true).put("next_offset", 20).put("session_id", "new-session"))
        val page = ForkCatalog.parseNewDrama(root)
        assertEquals(listOf("7724346383913716798", "7724254646578973758"), page.cards.map { it.id })
        assertTrue(page.hasMore)
        assertEquals(20, page.nextOffset)
        assertEquals("new-session", page.sessionId)
    }

    @Test fun calendarSeparatesOnlineAndUpcomingItems() {
        val onlineRow = JSONObject().put("is_online", true).put("item_id", 0)
            .put("subscribe_data", video("7721626125369084952").put("title", "玫瑰与白粥"))
            .put("schedule_publish_time", 1798646611L)
            .put("sub_title_list", JSONArray().put(JSONObject().put("content", "爱情")))
        val upcomingRow = JSONObject().put("is_online", false).put("item_id", "7697948393020083262")
            .put("name", "皇牌特工").put("cover", "https://example.com/up.jpg")
            .put("item_desc", "特工简介").put("schedule_publish_time", 1798733400L)
            .put("sub_info", "预计1月1日上线").put("expected_rec_text", "15.3万人预约")
            .put("categories", JSONArray().put("都市")).put("tag_info", JSONObject().put("text", "首发"))
        val schema = JSONObject()
            .put("date_list", JSONArray().put("20261231").put("20270101"))
            .put("current_date", "20261231").put("default_date", "20261231")
        val root = JSONObject().put("code", 0).put("data", JSONObject()
            .put("calendar_schema", schema)
            .put("subscribe_items", JSONArray().put(onlineRow).put(upcomingRow))
            .put("has_more", true).put("next_offset", 24).put("session_id", "cal-session")
            .put("calendar_loc_info", JSONObject().put("down_has_more", false)))

        val page = ForkCatalog.parseCalendar(root, offset = 0)
        assertEquals(listOf("20261231", "20270101"), page.dates)
        assertEquals("20261231", page.defaultDate)
        assertEquals(2, page.items.size)

        val online = page.items[0]
        assertTrue(online.online)
        assertEquals("7721626125369084952", online.card!!.id)
        assertEquals(listOf("爱情"), online.tags)

        val upcoming = page.items[1]
        assertFalse(upcoming.online)
        assertNull(upcoming.card)
        assertEquals("皇牌特工", upcoming.title)
        assertEquals("特工简介", upcoming.summary)
        assertEquals(1798733400_000L, upcoming.publishAtMs)
        assertEquals("首发", upcoming.badge)
        // 预约文案不作为标签展示
        assertEquals(listOf("都市"), upcoming.tags)
        val label = upcoming.releaseTimeLabel(nowMs = 1798646611_000L)
        assertEquals("预计1月1日上线", label)
        assertTrue(page.hasMore)
    }

    @Test fun calendarFormatsReleaseTimeFromTimestampWhenTextMissing() {
        val upcoming = ForkCalendarItem(
            key = "u", title = "剧", cover = "", summary = "", tags = emptyList(), online = false,
            card = null, publishAtMs = 1798733400_000L, publishText = "", badge = "",
        )
        val now = java.time.ZonedDateTime.of(2026, 12, 31, 12, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai"))
            .toInstant().toEpochMilli()
        assertTrue(upcoming.releaseTimeLabel(now).contains("1月1日"))
    }
}
