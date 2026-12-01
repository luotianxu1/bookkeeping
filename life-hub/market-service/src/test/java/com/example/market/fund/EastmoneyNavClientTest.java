package com.example.market.fund;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EastmoneyNavClientTest {

    private static String page(String... rows) {
        StringBuilder sb = new StringBuilder("{\"ErrCode\":0,\"Data\":{\"LSJZList\":[");
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(rows[i]);
        }
        sb.append("],\"TotalCount\":880}}");
        return sb.toString();
    }

    private static String row(String date, String nav, String accNav, String rate) {
        return "{\"FSRQ\":\"" + date + "\",\"DWJZ\":\"" + nav + "\",\"LJJZ\":\"" + accNav
            + "\",\"JZZZL\":\"" + rate + "\"}";
    }

    @Test void parsesLatestNavWithDateAndChangeRate() throws Exception {
        String body = page(
            row("2026-11-30", "1.4312", "1.4312", "10.08"),
            row("2026-11-27", "1.3001", "1.3001", "12.41"));
        List<Map<String, Object>> items = EastmoneyNavClient.fetch("017994", 1, url -> body);
        assertEquals(2, items.size());
        assertEquals("2026-11-30", items.get(0).get("date"));
        assertEquals("1.4312", items.get(0).get("nav"));
        assertEquals("10.08", items.get(0).get("changeRate"));
        assertEquals("2026-11-27", items.get(1).get("date"));
    }

    @Test void stopsWhenPageHasFewerThanTwentyRows() throws Exception {
        String body = page(row("2026-11-30", "1.4312", "1.4312", "10.08"));
        AtomicInteger calls = new AtomicInteger();
        List<Map<String, Object>> items = EastmoneyNavClient.fetch("017994", 3, url -> {
            calls.incrementAndGet();
            return body;
        });
        assertEquals(1, calls.get(), "不足20条应停止翻页");
        assertEquals(1, items.size());
    }

    @Test void throwsOnErrCode() {
        String body = "{\"ErrCode\":-999,\"Data\":\"\"}";
        assertThrows(IllegalStateException.class,
            () -> EastmoneyNavClient.fetch("017994", 1, url -> body));
    }

    @Test void emptyListReturnsEmpty() throws Exception {
        String body = "{\"ErrCode\":0,\"Data\":{\"LSJZList\":[]}}";
        assertTrue(EastmoneyNavClient.fetch("017994", 1, url -> body).isEmpty());
    }
}
