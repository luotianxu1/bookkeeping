package com.example.market.fund;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EastmoneyFundInfoClientTest {

    private static final String BODY =
        "{\"Datas\":{\"FCODE\":\"014002\",\"SHORTNAME\":\"浦银全球智能科技(QDII)C\","
            + "\"FULLNAME\":\"浦银国际全球智能科技混合型证券投资基金(QDII)\",\"FTYPE\":\"QDII-普通股票\"}}";

    @Test void parsesFundTypeFromDatas() throws Exception {
        Map<String, String> info = EastmoneyFundInfoClient.fetch("014002", url -> BODY);
        assertEquals("QDII-普通股票", info.get("fundType"));
        assertEquals("浦银全球智能科技(QDII)C", info.get("shortName"));
    }

    @Test void throwsWhenDatasMissing() {
        assertThrows(IllegalStateException.class,
            () -> EastmoneyFundInfoClient.fetch("014002", url -> "{\"ErrCode\":0}"));
    }

    @Test void throwsWhenFundTypeBlank() {
        String body = "{\"Datas\":{\"FCODE\":\"014002\",\"FTYPE\":\"--\"}}";
        assertThrows(IllegalStateException.class,
            () -> EastmoneyFundInfoClient.fetch("014002", url -> body));
    }

    @Test void requestUrlCarriesFundCode() throws Exception {
        String[] captured = new String[1];
        EastmoneyFundInfoClient.fetch("014002", url -> {
            captured[0] = url;
            return BODY;
        });
        assertTrue(captured[0].endsWith("&FCODE=014002"));
    }
}
