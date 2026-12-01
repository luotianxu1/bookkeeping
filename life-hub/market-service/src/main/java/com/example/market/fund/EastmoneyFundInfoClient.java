package com.example.market.fund;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 东财基金基本信息：FundMNDetailInformation。
 *
 * <p>取基金在监管备案的真实分类 FTYPE（如"指数型-海外股票""QDII-混合偏股""混合型-偏股"），
 * 用于结算节奏判定——跨境基金（QDII/海外）净值 T+2 交易日披露，境内基金 T+1 当日披露。
 * 相比新浪的"基金类型"标注，东财对 QDII 的归类更可靠（新浪会把部分 QDII 错标为"股票型"）。
 * 接口免 Referer，直接返回 JSON。</p>
 */
final class EastmoneyFundInfoClient {

    private static final String BASE_URL =
        "https://fundmobapi.eastmoney.com/FundMNewApi/FundMNDetailInformation"
            + "?deviceid=Wap&plat=Wap&product=EFund&version=6.2.5";
    private static final Map<String, String> HEADERS = Map.of("User-Agent", "Mozilla/5.0");

    /** HTTP 抓取器，便于单测注入 */
    interface Fetcher {
        String get(String url) throws Exception;
    }

    private static final Fetcher DEFAULT_FETCHER = url ->
        FundHttp.get(url, StandardCharsets.UTF_8, 10, HEADERS);

    private EastmoneyFundInfoClient() {
    }

    /** 返回 {fundType, shortName}；接口失败或未匹配时抛异常，由调用方决定降级 */
    static Map<String, String> fetch(String code) throws Exception {
        return fetch(code, DEFAULT_FETCHER);
    }

    static Map<String, String> fetch(String code, Fetcher fetcher) throws Exception {
        String body = fetcher.get(BASE_URL + "&FCODE=" + code);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode datas = mapper.readTree(body).path("Datas");
        if (datas.isMissingNode() || datas.isNull()) {
            throw new IllegalStateException("东财基金信息未匹配: code=" + code);
        }
        String fundType = datas.path("FTYPE").asText(null);
        if (fundType == null || fundType.isBlank() || "--".equals(fundType)) {
            throw new IllegalStateException("东财基金信息缺少类型: code=" + code);
        }
        return Map.of(
            "fundType", fundType,
            "shortName", datas.path("SHORTNAME").asText(null) == null ? "" : datas.path("SHORTNAME").asText()
        );
    }
}
