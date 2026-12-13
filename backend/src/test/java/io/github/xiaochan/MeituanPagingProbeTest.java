package io.github.xiaochan;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 验证美团赏金"常态翻页"到底能翻多少页 —— 判定"浅拉取"是否真是缺陷。 */
@Disabled("直连上游、消耗配额，仅在需要重新确认上游翻页语义时手动运行")
class MeituanPagingProbeTest {

    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";

    @Test
    void probe() throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_paging.txt"), true, StandardCharsets.UTF_8);
        String first = XiaochanHttp.getMeituanList(LON, LAT, "").getPagePvId();
        out.println("首页游标 = " + first);
        Set<String> allNames = new HashSet<>();
        out.println("--- 持续传同一游标，观察是否还能拿到新数据 ---");
        for (int page = 0; page < 12; page++) {
            XcMeituanshangjinPageVO vo = XiaochanHttp.getMeituanList(LON, LAT, page == 0 ? "" : first);
            List<StoreInfo> list = vo == null ? null : vo.getStoreInfos();
            int n = list == null ? 0 : list.size();
            int before = allNames.size();
            if (list != null) {
                for (StoreInfo s : list) allNames.add(s.getName() + "|" + s.getPromotionId());
            }
            out.println("第" + (page + 1) + "页: 条数=" + n + ", 本页新增=" + (allNames.size() - before)
                    + ", 累计=" + allNames.size() + ", 返回游标=" + (vo == null ? null : vo.getPagePvId()));
            if (n == 0 || allNames.size() == before) {
                out.println("  → 无新增，停止");
                break;
            }
            Thread.sleep(500);
        }
        out.close();
    }
}
