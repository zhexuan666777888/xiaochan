package io.github.xiaochan;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.QueryListVO;
import io.github.xiaocan.service.XiaoChanService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 复现并验证「小蚕满减」页签空白的修复。
 * <p>
 * 用内存库启动，避免与正在运行的后端争抢文件库（H2 AUTO_SERVER 锁）。
 * 历史数据分支在本测试中为空（内存库没有历史），
 * 因此本测试**专门验证实时关键词回退这一半**——它正是被 number=30 打废的那一半。
 * <p>
 * 手动运行：
 * mvn -o test -DskipTests=false -Dtest=XiaochanFallbackFixProbeTest "-DfailIfNoTests=false"
 * "-Djunit.jupiter.conditions.deactivate=org.junit.jupiter.engine.extension.DisabledCondition"
 */
@Disabled("手动探针：会真实请求上游，默认不参与构建")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:xcfbprobe;MODE=MySQL;DB_CLOSE_DELAY=-1;"
                + "DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;NON_KEYWORDS=USER"
})
class XiaochanFallbackFixProbeTest {

    @Resource
    private XiaoChanService xiaoChanService;

    @Test
    void probe() throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_fixprobe.txt"),
                true, StandardCharsets.UTF_8);

        String[][] cases = {
                {"泰州海陵", "119.94094831349206", "32.4766960436508", "321200"},
                {"无锡惠山", "120.310853", "31.66395", "320206"},
        };

        int totalNonEmpty = 0;
        for (String[] c : cases) {
            QueryListVO vo = new QueryListVO();
            vo.setLongitude(c[1]);
            vo.setLatitude(c[2]);
            vo.setCityCode(Integer.valueOf(c[3]));
            vo.setPageNum(1);
            vo.setPageSize(30);
            vo.setAvailabilityFilter("ALL");

            long t = System.currentTimeMillis();
            List<StoreInfo> r = xiaoChanService.query(vo);
            long cost = System.currentTimeMillis() - t;

            out.println("=== " + c[0] + " (cityCode=" + c[3] + ") ===");
            out.println("  返回条数=" + (r == null ? -1 : r.size()) + "  用时=" + cost + "ms");
            if (r != null && !r.isEmpty()) {
                totalNonEmpty++;
                r.stream().limit(8).forEach(s -> out.println("    - " + s.getName()
                        + " | 实付=" + s.getPrice() + " 返=" + s.getRebatePrice()
                        + " 距离=" + s.getDistanceStr() + " 类型=" + s.getStoreTypeEnum()));
            }
            out.println();
        }

        out.println("=== 结论 ===");
        out.println("有数据的地址数 = " + totalNonEmpty + "/" + cases.length);
        out.println("修复前该值恒为 0（回退关键词一律 number=30 越界 -> 参数错误 -> 空列表）");
        Assertions.assertTrue(totalNonEmpty > 0,
                "小蚕满减列表不应为空：回退关键词必须使用 <=20 的 number");
        out.close();
    }
}
