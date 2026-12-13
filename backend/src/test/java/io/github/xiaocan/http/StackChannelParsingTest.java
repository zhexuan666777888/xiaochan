package io.github.xiaocan.http;

import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.util.StackRebateCalculator;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StackChannelParsingTest {
    @Test
    void xiaoxiaoKeepsRealStockOnBothSidesAndSkipsPlaceholders() {
        JSONObject shop = JSONObject.parseObject("""
                {"name":"新街小馆","id":"xx-1","distance":2.16,"platform_abbr":"mt",
                 "task_details":[
                   {"task_id":"a","cashback_type":0,"condition_value":20,"reward_value":10,"remaining_quota":2},
                   {"task_id":"b","cashback_type":1,"condition_value":50,"reward_value":15,"remaining_quota":0},
                   {"task_id":"c","cashback_type":1,"condition_value":25,"reward_value":10,"remaining_quota":4},
                   {"task_id":"d","cashback_type":0,"remaining_quota":99,"is_false_data":true}
                 ]}
                """);
        List<StoreInfo> offers = new ArrayList<>();
        ReflectionTestUtils.invokeMethod(XiaoxiaoHttp.class, "parseStoreToStoreInfos", shop, offers);
        assertEquals(List.of(2, 0, 4), offers.stream().map(StoreInfo::getLeftNumber).toList());
        assertFalse(StackRebateCalculator.buildOpportunity(offers.get(0), offers.get(1), LocalTime.NOON).getBothAvailable());
        assertTrue(StackRebateCalculator.buildOpportunity(offers.get(0), offers.get(2), LocalTime.NOON).getBothAvailable());
    }

    @Test
    void waimaiKeepsDifferentPlansAndDoesNotRoundTheRateBeforeCalculatingMoney() {
        JSONObject response = JSONObject.parseObject("""
                {"code":200,"data":{"data":[{"id":"wm-1","shopName":"新街小馆","shopPlatformType":2,
                  "distance":"2.1km","overbearfoodList":[
                    {"id":"sku-A","takeawayPlatform":"meituan","mealType":"return_money_food",
                     "surplusNumber":0,"meituanRatio":26.25,"maxReturnMoney":15},
                    {"id":"sku-B","takeawayPlatform":"meituan","mealType":"return_money_food",
                     "surplusNumber":3,"meituanRatio":22.5,"maxReturnMoney":13}
                  ]}]}}
                """);
        WmPageVO page = ReflectionTestUtils.invokeMethod(WmmtHttp.class, "parseShopListResponse", response);
        assertNotNull(page);
        var offers = page.getStoreInfos();
        assertAll(
                () -> assertNotEquals(offers.get(0).getPromotionId(), offers.get(1).getPromotionId()),
                () -> assertEquals(0, new BigDecimal("0.2625").compareTo(offers.get(0).getRebateRatio())),
                () -> assertEquals(0, new BigDecimal("0.225").compareTo(offers.get(1).getRebateRatio())));
    }
}
