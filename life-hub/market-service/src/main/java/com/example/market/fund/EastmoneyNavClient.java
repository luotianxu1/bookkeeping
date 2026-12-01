package com.example.market.fund;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 天天基金（东财）基金净值：api.fund.eastmoney.com/f10/lsjz。
 *
 * <p>东财的当日净值披露普遍早于新浪通道，用于补上新浪净值滞后的短板。
 * 接口每页硬上限 20 条，且必须带 Referer: fundf10.eastmoney.com（否则 ErrCode=-999）。
 * 返回字段 FSRQ=净值日期、DWJZ=单位净值、LJJZ=累计净值、JZZZL=日涨跌幅，倒序。</p>
 *
 * <p>本客户端只取最近若干页（默认 1 页 20 条），足够覆盖"最新净值 + 前收"的计算；
 * 长周期历史仍由 {@link SinaNavHistoryClient} 承担（单页千行，成本更低）。</p>
 */
final class EastmoneyNavClient {

    private static final String BASE_URL = "https://api.fund.eastmoney.com/f10/lsjz";
    private static final Map<String, String> HEADERS = Map.of(
        "User-Agent", "Mozilla/5.0",
        "Referer", "https://fundf10.eastmoney.com/"
    );

    /** HTTP 抓取器，便于单测注入；生产走 FundHttp */
    interface Fetcher {
        String get(String url) throws Exception;
    }

    private static final Fetcher DEFAULT_FETCHER = url ->
        FundHttp.get(url, StandardCharsets.UTF_8, 10, HEADERS);

    private EastmoneyNavClient() {
    }

    /** 取最近 maxPages 页（每页 20 条）净值，倒序；items: date/nav/accNav/changeRate */
    static List<Map<String, Object>> fetch(String code, int maxPages) throws Exception {
        return fetch(code, maxPages, DEFAULT_FETCHER);
    }

    /** 可注入 fetcher 的实现，供单测覆盖解析与分页 */
    static List<Map<String, Object>> fetch(String code, int maxPages, Fetcher fetcher) throws Exception {
        List<Map<String, Object>> items = new ArrayList<>();
        ObjectMapper mapper = new ObjectMapper();
        for (int page = 1; page <= maxPages; page++) {
            String url = BASE_URL + "?fundCode=" + code
                + "&pageIndex=" + page + "&pageSize=20";
            String body = fetcher.get(url);
            JsonNode root = mapper.readTree(body);
            if (root.path("ErrCode").asInt() != 0) {
                throw new IllegalStateException("东财净值返回错误: code=" + code
                    + ", errCode=" + root.path("ErrCode").asInt());
            }
            JsonNode list = root.path("Data").path("LSJZList");
            if (!list.isArray() || list.isEmpty()) {
                break;
            }
            for (JsonNode row : list) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("date", row.path("FSRQ").asText(""));
                item.put("nav", row.path("DWJZ").asText(""));
                item.put("accNav", row.path("LJJZ").asText(""));
                item.put("changeRate", row.path("JZZZL").asText(""));
                items.add(item);
            }
            if (list.size() < 20) {
                break;
            }
        }
        return items;
    }
}
