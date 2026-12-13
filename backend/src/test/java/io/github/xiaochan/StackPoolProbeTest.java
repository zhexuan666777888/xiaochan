package io.github.xiaochan;

import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.util.StoreNameMatcher;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import jakarta.annotation.Resource;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 复现「嘉利华府庄园：搜索能看到、常态看不到」的池子级差异。
 * <p>
 * 这是场景级回归探针：直连上游、请求量较大，默认不参与测试运行。
 * 需要确认线上表现时手动执行，结果落在 logs/_poolprobe.txt。
 */
@Disabled("场景回归探针，直连上游且请求量大，按需手动运行")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.task.scheduling.enabled=false"
})
class StackPoolProbeTest {

    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";
    private static final int CITY = 321200;
    private static final Long LOCATION_ID = 33L;

    private static final String[] TARGETS = {
            "这家炒菜巨好吃·炒范（惠山万达店）",
            "万香渝·重庆凉拌菜（惠山万达店）"
    };

    @Resource
    private StoreCompareService storeCompareService;
    @Resource
    private XiaoChanService xiaoChanService;
    @Resource
    private List<RatioRebatePlatformAdapter> adapters;

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void testManlingRebate() {
        System.out.println("========== 1. 测试 searchList('曼玲') ==========");
        try {
            List<StoreInfo> searchRes = xiaoChanService.searchList("曼玲", 320200, LON, LAT);
            System.out.println("xiaoChanService.searchList('曼玲') 返回: " + (searchRes == null ? 0 : searchRes.size()));
            if (searchRes != null) {
                for (StoreInfo s : searchRes) {
                    System.out.println("  search -> " + s.getName() + " | typeEnum=" + s.getStoreTypeEnum() + " | price=" + s.getPrice() + " | rebate=" + s.getRebatePrice());
                }
            }
        } catch (Exception e) {
            System.out.println("xiaoChanService.searchList('曼玲') 异常: " + e.getMessage());
        }

        System.out.println("========== 2. 测试 findStackRebateOpportunities(keyword='曼玲') ==========");
        StoreCompareQueryDTO dto = new StoreCompareQueryDTO();
        dto.setLongitude(LON);
        dto.setLatitude(LAT);
        dto.setCityCode(320200);
        dto.setKeyword("曼玲");
        dto.setLocationId(LOCATION_ID);
        try {
            List<StackRebateVO> res = storeCompareService.findStackRebateOpportunities(dto);
            System.out.println("findStackRebateOpportunities('曼玲') 返回: " + (res == null ? 0 : res.size()));
            if (res != null) {
                for (StackRebateVO vo : res) {
                    System.out.println("  stack -> " + vo.getStoreName() + " | netCost=" + vo.getNetCost() + " | 平台=" + vo.getRatioPlatformName() + " | 比例=" + vo.getRebateRatio());
                }
            }
        } catch (Exception e) {
            System.out.println("findStackRebateOpportunities('曼玲') 异常: " + e.getMessage());
        }

        System.out.println("========== 3. 测试 findStackRebateOpportunities(keyword=null) ==========");
        List<StoreInfo> rawXc = xiaoChanService.getList(320200, LON, LAT, 1500, LOCATION_ID);
        System.out.println("rawXc total = " + (rawXc != null ? rawXc.size() : 0));
        boolean xcHasManling = rawXc != null && rawXc.stream().anyMatch(s -> s.getName() != null && s.getName().contains("曼玲"));
        System.out.println("rawXc 是否包含曼玲: " + xcHasManling);

        for (RatioRebatePlatformAdapter a : adapters) {
            List<StoreInfo> rStores = a.fetchRatioStores(LON, LAT, null);
            boolean rHasManling = rStores != null && rStores.stream().anyMatch(s -> s.getName() != null && s.getName().contains("曼玲"));
            System.out.println("适配器 " + a.getPlatformName() + " (size=" + (rStores != null ? rStores.size() : 0) + ") 是否包含曼玲: " + rHasManling);
        }

        dto.setKeyword(null);
        try {
            List<StackRebateVO> res = storeCompareService.findStackRebateOpportunities(dto);
            System.out.println("findStackRebateOpportunities(null) 返回: " + (res == null ? 0 : res.size()));
            boolean foundManling = false;
            if (res != null) {
                for (StackRebateVO vo : res) {
                    if (vo.getStoreName() != null && vo.getStoreName().contains("曼玲")) {
                        foundManling = true;
                        System.out.println("  ★ 常态池找到曼玲: " + vo.getStoreName() + " | netCost=" + vo.getNetCost());
                    }
                }
            }
            System.out.println("常态池是否包含曼玲: " + foundManling);
        } catch (Exception e) {
            System.out.println("findStackRebateOpportunities(null) 异常: " + e.getMessage());
        }
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_poolprobe.txt"), true, StandardCharsets.UTF_8);

        runCase("【常态：keyword=null】", null);
        runCase("【常态：keyword=null（重复打开，验证缓存）】", null);
        runCase("【搜索：keyword=炒菜】", "炒菜");
        runCase("【搜索：keyword=万香渝】", "万香渝");

        log("### 结束");
        out.close();
    }

    private void runCase(String title, String keyword) {
        log("");
        log("======================= " + title);

        // ---------- 1. 实际服务结果 ----------
        StoreCompareQueryDTO dto = new StoreCompareQueryDTO();
        dto.setLongitude(LON);
        dto.setLatitude(LAT);
        dto.setCityCode(CITY);
        dto.setLocationId(LOCATION_ID);
        dto.setKeyword(keyword);
        List<StackRebateVO> result;
        try {
            result = storeCompareService.findStackRebateOpportunities(dto);
        } catch (Exception e) {
            log("  服务异常: " + e);
            return;
        }
        log("  → 返回 " + result.size() + " 条:");
        for (StackRebateVO vo : result) {
            log("      " + vo.getStoreName() + " | 平台=" + vo.getRatioPlatformName()
                    + " | 净成本=" + vo.getNetCost() + " | 免单=" + vo.getIsFreeMeal()
                    + " | 名额=" + vo.getBothAvailable() + " | 时段内=" + vo.getBothInTime());
        }
        for (String t : TARGETS) {
            boolean hit = result.stream().anyMatch(v -> t.equals(v.getStoreName()));
            log("  命中目标[" + t + "] = " + hit);
        }

        // ---------- 2. 基础满返池（小蚕满减 + 歪麦满减）----------
        List<StoreInfo> base = new ArrayList<>();
        try {
            List<StoreInfo> list = xiaoChanService.getList(CITY, LON, LAT, 150);
            if (list != null) {
                list.stream()
                        .filter(s -> s.getStoreTypeEnum() == io.github.xiaocan.model.enums.StoreTypeEnum.XC_MANJIAN
                                && Integer.valueOf(1).equals(s.getType())
                                && s.getPrice() != null && s.getRebatePrice() != null)
                        .forEach(base::add);
            }
            log("  小蚕满减池(≥type1/有价) = " + base.size() + " 条");
        } catch (Exception e) {
            log("  小蚕满减拉取失败: " + e);
        }
        for (String t : TARGETS) {
            log("      基础池含[" + t + "] = " + base.stream().anyMatch(s -> t.equals(s.getName())));
        }

        // ---------- 3. 比例返池 ----------
        List<StoreInfo> ratio = new ArrayList<>();
        for (RatioRebatePlatformAdapter a : adapters) {
            try {
                List<StoreInfo> stores = a.fetchRatioStores(LON, LAT, keyword);
                int before = ratio.size();
                if (stores != null) {
                    for (StoreInfo s : stores) s.setStoreCategory(a.getPlatformName());
                    stores.stream().filter(s -> s.getType() == null || Integer.valueOf(1).equals(s.getType()))
                            .forEach(ratio::add);
                }
                log("  适配器 " + a.getPlatformName() + " 原样=" + (stores == null ? 0 : stores.size())
                        + ", type过滤后净增=" + (ratio.size() - before));
            } catch (Exception e) {
                log("  适配器 " + a.getPlatformName() + " 异常: " + e);
            }
        }
        log("  比例返池合计 = " + ratio.size() + " 条");

        long withRatio = ratio.stream().filter(s -> s.getRebateRatio() != null
                && s.getRebateRatio().compareTo(java.math.BigDecimal.ZERO) > 0).count();
        log("      其中 rebateRatio>0 的 = " + withRatio);

        for (String t : TARGETS) {
            log("      --- 比例返池中与[" + t + "]同名的候选:");
            ratio.stream().filter(s -> t.equals(s.getName())).forEach(s -> log("          同名: " + s.getName()
                    + " 平台=" + s.getStoreCategory() + " ratio=" + s.getRebateRatio()
                    + " max=" + s.getRebateMax() + " type=" + s.getType() + " left=" + s.getLeftNumber()
                    + " st=" + s.getStoreTypeEnum()));
            // 相似度排名
            log("      --- 比例返池中与[" + t + "]相似度 Top5:");
            ratio.stream()
                    .filter(s -> s.getRebateRatio() != null && s.getRebateRatio().compareTo(java.math.BigDecimal.ZERO) > 0)
                    .map(s -> new double[]{StoreNameMatcher.calculateSimilarity(t, s.getName()), s.hashCode()})
                    .sorted((x, y) -> Double.compare(y[0], x[0]))
                    .limit(5)
                    .forEach(x -> log("          sim=" + x[0]));
            ratio.stream()
                    .filter(s -> s.getRebateRatio() != null && s.getRebateRatio().compareTo(java.math.BigDecimal.ZERO) > 0)
                    .sorted((a, b) -> Double.compare(
                            StoreNameMatcher.calculateSimilarity(t, b.getName()),
                            StoreNameMatcher.calculateSimilarity(t, a.getName())))
                    .limit(5)
                    .forEach(s -> log("          sim=" + StoreNameMatcher.calculateSimilarity(t, s.getName())
                            + "  " + s.getName() + "  [" + s.getStoreCategory() + " ratio=" + s.getRebateRatio() + "]"));
        }
    }
}
