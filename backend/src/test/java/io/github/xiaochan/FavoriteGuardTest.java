package io.github.xiaochan;

import io.github.xiaocan.tasks.FavoriteGuardTask;
import io.github.xiaocan.tasks.FavoriteGuardTask.StoreState;
import io.github.xiaocan.util.XiaoChanSnapshotParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

/**
 * 收藏护航判定口径测试：放单边沿 / 低价 / 免单 的触发与优先级，
 * 以及快照 sku_name「满X返Y」的解析口径（与本地快照池共用 XiaoChanSnapshotParser）。
 */
public class FavoriteGuardTest {

    private static StoreState state(int totalLeft, String minNetPay) {
        return new StoreState(totalLeft, minNetPay == null ? null : new BigDecimal(minNetPay), "满20返16", "测试店");
    }

    @Test
    @DisplayName("放单边沿：上一轮无可抢 -> 本轮有可抢才触发；重启首轮(prev=null)不触发")
    public void testRestockEdge() {
        Assertions.assertEquals("RESTOCK", FavoriteGuardTask.evaluateKind(state(0, null), state(10, "12")),
                "无名额 -> 有名额应判定为放单");
        Assertions.assertEquals("RESTOCK", FavoriteGuardTask.evaluateKind(StoreState.EMPTY, state(3, "18")),
                "首条快照出现名额（上一轮无记录状态）也算放单");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(null, state(10, "12")),
                "重启首轮 prev=null 只建基线，不推放单");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(state(5, "20"), state(8, "20")),
                "一直有名额不触发放单");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(state(5, "20"), state(0, null)),
                "名额消失不是放单");
    }

    @Test
    @DisplayName("低价/免单状态检测：有名额且净付达标即触发，无需边沿")
    public void testCheapAndFree() {
        Assertions.assertEquals("CHEAP", FavoriteGuardTask.evaluateKind(null, state(6, "5")),
                "重启首轮也能直接推低价（状态检测）");
        Assertions.assertEquals("FREE", FavoriteGuardTask.evaluateKind(state(0, null), state(4, "0")),
                "净付 0 元判定为免单");
        Assertions.assertEquals("FREE", FavoriteGuardTask.evaluateKind(state(2, "3"), state(4, "-1.5")),
                "倒赚（负净付）也按免单处理");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(state(6, "20"), state(6, "5.01")),
                "净付超过阈值且非放单边沿时不触发");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(null, state(0, "3")),
                "无名额时即使价格低也不推（抢不到）");
        Assertions.assertNull(FavoriteGuardTask.evaluateKind(null, state(6, null)),
                "解析不出金额（脏数据）不推价格类提醒");
    }

    @Test
    @DisplayName("优先级：同时满足时免单 > 低价 > 放单")
    public void testPriority() {
        Assertions.assertEquals("FREE", FavoriteGuardTask.evaluateKind(state(0, "4"), state(5, "0")),
                "放单+免单同时命中取免单");
        Assertions.assertEquals("CHEAP", FavoriteGuardTask.evaluateKind(state(0, "4"), state(5, "4")),
                "放单+低价同时命中取低价");
    }

    @Test
    @DisplayName("快照 sku_name 解析：满X返Y 还原 price/rebatePrice，脏数据返回 null")
    public void testSnapshotParse() {
        BigDecimal[] ok = XiaoChanSnapshotParser.parseManjianSkuName("满35返8");
        Assertions.assertNotNull(ok);
        Assertions.assertEquals(0, new BigDecimal("35").compareTo(ok[0]));
        Assertions.assertEquals(0, new BigDecimal("8").compareTo(ok[1]));

        BigDecimal[] decimal = XiaoChanSnapshotParser.parseManjianSkuName("满20.5返3.00");
        Assertions.assertNotNull(decimal);
        Assertions.assertEquals(0, new BigDecimal("20.5").compareTo(decimal[0]));
        Assertions.assertEquals(0, new BigDecimal("3.00").compareTo(decimal[1]));

        Assertions.assertNull(XiaoChanSnapshotParser.parseManjianSkuName("返20%最高10"), "比例返格式不解析");
        Assertions.assertNull(XiaoChanSnapshotParser.parseManjianSkuName("未知"));
        Assertions.assertNull(XiaoChanSnapshotParser.parseManjianSkuName(null));
        Assertions.assertNull(XiaoChanSnapshotParser.parseManjianSkuName("满abc返d"), "非数字不解析");
    }

    @Test
    @DisplayName("放单边沿辅助判定：当低价/免单当日已推过且再次0->N补货时，isRestockEdge可识别二次放单")
    public void testIsRestockEdge() {
        Assertions.assertTrue(FavoriteGuardTask.isRestockEdge(state(0, "4"), state(5, "4")));
        Assertions.assertFalse(FavoriteGuardTask.isRestockEdge(null, state(5, "4")));
        Assertions.assertFalse(FavoriteGuardTask.isRestockEdge(state(2, "4"), state(5, "4")));
    }
}
