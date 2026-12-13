package io.github.xiaochan;

import io.github.xiaocan.http.WmmtHttp;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.util.StoreNameMatcher;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.util.List;

@org.junit.jupiter.api.Tag("live")
@Slf4j
public class CaseDiagnosticTest {

    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";
    private static final Integer CITY_CODE = 320200; // 无锡市惠山区
    private static final String CITY_NAME = "无锡市";

    @Test
    public void testSearchBothStores() {
        log.info("========== 1. 现场实测搜索【这家炒菜巨好吃】 ==========");
        try {
            List<StoreInfo> xcSearch1 = XiaochanHttp.searchList("这家炒菜巨好吃", CITY_CODE, LON, LAT, 0, 15);
            log.info("小蚕满减搜索【这家炒菜巨好吃】返回: {} 家", xcSearch1 != null ? xcSearch1.size() : 0);
            if (xcSearch1 != null) {
                for (StoreInfo s : xcSearch1) {
                    log.info("  -> 小蚕满减: name={}, price={}, rebate={}, type={}, left={}, time={}-{}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getStoreTypeEnum(), s.getLeftNumber(), s.getStartTime(), s.getEndTime());
                }
            }
        } catch (Exception e) {
            log.error("小蚕满减搜索这家炒菜巨好吃异常", e);
        }

        try {
            XcMeituanshangjinPageVO mtSearch1 = XiaochanHttp.searchMeituanList(LON, LAT, "这家炒菜巨好吃", "");
            List<StoreInfo> mtStores1 = mtSearch1 != null ? mtSearch1.getStoreInfos() : null;
            log.info("小蚕赏金搜索【这家炒菜巨好吃】返回: {} 家", mtStores1 != null ? mtStores1.size() : 0);
            if (mtStores1 != null) {
                for (StoreInfo s : mtStores1) {
                    log.info("  -> 小蚕赏金: name={}, ratio={}, max={}, left={}",
                            s.getName(), s.getRebateRatio(), s.getRebateMax(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("小蚕赏金搜索这家炒菜巨好吃异常", e);
        }

        try {
            WmmtShopListDTO dto = new WmmtShopListDTO();
            dto.setLongitude(LON);
            dto.setLatitude(LAT);
            dto.setName("这家炒菜巨好吃");
            WmPageVO wmVo1 = WmmtHttp.getShopList("", CITY_NAME, dto);
            List<StoreInfo> wmStores1 = wmVo1 != null ? wmVo1.getStoreInfos() : null;
            log.info("歪麦搜索【这家炒菜巨好吃】返回: {} 家", wmStores1 != null ? wmStores1.size() : 0);
            if (wmStores1 != null) {
                for (StoreInfo s : wmStores1) {
                    log.info("  -> 歪麦: name={}, price={}, rebate={}, ratio={}, type={}, left={}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getRebateRatio(), s.getStoreTypeEnum(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("歪麦搜索这家炒菜巨好吃异常", e);
        }

        log.info("========== 2. 现场实测搜索【万香渝】 ==========");
        try {
            List<StoreInfo> xcSearch2 = XiaochanHttp.searchList("万香渝", CITY_CODE, LON, LAT, 0, 15);
            log.info("小蚕满减搜索【万香渝】返回: {} 家", xcSearch2 != null ? xcSearch2.size() : 0);
            if (xcSearch2 != null) {
                for (StoreInfo s : xcSearch2) {
                    log.info("  -> 小蚕满减: name={}, price={}, rebate={}, type={}, left={}, time={}-{}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getStoreTypeEnum(), s.getLeftNumber(), s.getStartTime(), s.getEndTime());
                }
            }
        } catch (Exception e) {
            log.error("小蚕满减搜索万香渝异常", e);
        }

        try {
            XcMeituanshangjinPageVO mtSearch2 = XiaochanHttp.searchMeituanList(LON, LAT, "万香渝", "");
            List<StoreInfo> mtStores2 = mtSearch2 != null ? mtSearch2.getStoreInfos() : null;
            log.info("小蚕赏金搜索【万香渝】返回: {} 家", mtStores2 != null ? mtStores2.size() : 0);
            if (mtStores2 != null) {
                for (StoreInfo s : mtStores2) {
                    log.info("  -> 小蚕赏金: name={}, ratio={}, max={}, left={}",
                            s.getName(), s.getRebateRatio(), s.getRebateMax(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("小蚕赏金搜索万香渝异常", e);
        }

        try {
            WmmtShopListDTO dto2 = new WmmtShopListDTO();
            dto2.setLongitude(LON);
            dto2.setLatitude(LAT);
            dto2.setName("万香渝");
            WmPageVO wmVo2 = WmmtHttp.getShopList("", CITY_NAME, dto2);
            List<StoreInfo> wmStores2 = wmVo2 != null ? wmVo2.getStoreInfos() : null;
            log.info("歪麦搜索【万香渝】返回: {} 家", wmStores2 != null ? wmStores2.size() : 0);
            if (wmStores2 != null) {
                for (StoreInfo s : wmStores2) {
                    log.info("  -> 歪麦: name={}, price={}, rebate={}, ratio={}, type={}, left={}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getRebateRatio(), s.getStoreTypeEnum(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("歪麦搜索万香渝异常", e);
        }
    }

    @Test
    public void testNormalFetchCoverage() {
        log.info("========== 3. 现场实测常态拉取（无搜索词） ==========");
        // 小蚕满返 getList 多页
        for (int page = 0; page < 5; page++) {
            try {
                List<StoreInfo> list = XiaochanHttp.getList(CITY_CODE, LON, LAT, page * 30);
                log.info("常态小蚕满返第 {} 页返回: {} 家", page + 1, list != null ? list.size() : 0);
                if (list != null) {
                    for (StoreInfo s : list) {
                        if (s.getName() != null && (s.getName().contains("炒菜") || s.getName().contains("万香渝") || s.getName().contains("惠山"))) {
                            log.info("  ★ 常态小蚕满减命中相关门店: name={}, price={}, rebate={}, left={}",
                                    s.getName(), s.getPrice(), s.getRebatePrice(), s.getLeftNumber());
                        }
                    }
                }
            } catch (Exception e) {
                log.error("常态小蚕满返异常", e);
                break;
            }
        }

        // 小蚕赏金 getMeituanList 多页
        String pvId = "";
        for (int page = 0; page < 8; page++) {
            try {
                XcMeituanshangjinPageVO vo = XiaochanHttp.getMeituanList(LON, LAT, pvId);
                int size = (vo != null && vo.getStoreInfos() != null) ? vo.getStoreInfos().size() : 0;
                log.info("常态小蚕美团赏金第 {} 页返回: {} 家", page + 1, size);
                if (vo != null && vo.getStoreInfos() != null) {
                    for (StoreInfo s : vo.getStoreInfos()) {
                        if (s.getName() != null && (s.getName().contains("炒菜") || s.getName().contains("万香渝") || s.getName().contains("惠山"))) {
                            log.info("  ★ 常态小蚕赏金命中相关门店: name={}, ratio={}, max={}, left={}",
                                    s.getName(), s.getRebateRatio(), s.getRebateMax(), s.getLeftNumber());
                        }
                    }
                }
                if (vo == null || vo.getPagePvId() == null || vo.getPagePvId().equals(pvId)) {
                    break;
                }
                pvId = vo.getPagePvId();
            } catch (Exception e) {
                log.error("常态小蚕赏金异常", e);
                break;
            }
        }
    }

    @Test
    public void testManlingAndLisufu() {
        log.info("========== 诊断【曼玲】与【李苏福】 ==========");
        try {
            List<StoreInfo> xcManling = XiaochanHttp.searchList("曼玲", CITY_CODE, LON, LAT, 0, 30);
            log.info("小蚕满减搜索【曼玲】返回: {} 家", xcManling != null ? xcManling.size() : 0);
            if (xcManling != null) {
                for (StoreInfo s : xcManling) {
                    log.info("  -> 小蚕满减【曼玲】: name={}, price={}, rebate={}, type={}, left={}, time={}-{}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getType(), s.getLeftNumber(), s.getStartTime(), s.getEndTime());
                }
            }
        } catch (Exception e) {
            log.error("小蚕满减搜索曼玲异常", e);
        }

        try {
            XcMeituanshangjinPageVO mtManling = XiaochanHttp.searchMeituanList(LON, LAT, "曼玲", "");
            List<StoreInfo> mtStores = mtManling != null ? mtManling.getStoreInfos() : null;
            log.info("小蚕美团赏金搜索【曼玲】返回: {} 家", mtStores != null ? mtStores.size() : 0);
            if (mtStores != null) {
                for (StoreInfo s : mtStores) {
                    log.info("  -> 小蚕赏金【曼玲】: name={}, ratio={}, max={}, left={}",
                            s.getName(), s.getRebateRatio(), s.getRebateMax(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("小蚕赏金搜索曼玲异常", e);
        }

        try {
            List<StoreInfo> xcLisufu = XiaochanHttp.searchList("李苏福", CITY_CODE, LON, LAT, 0, 30);
            log.info("无锡小蚕满减搜索【李苏福】返回: {} 家", xcLisufu != null ? xcLisufu.size() : 0);
            if (xcLisufu != null) {
                for (StoreInfo s : xcLisufu) {
                    log.info("  -> 无锡小蚕满减【李苏福】: name={}, price={}, rebate={}, type={}, left={}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getType(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("小蚕满减搜索李苏福异常", e);
        }

        try {
            // 泰州海陵 (321200, 119.940028, 32.478346)
            List<StoreInfo> tzLisufu = XiaochanHttp.searchList("李苏福", 321200, "119.940028", "32.478346", 0, 30);
            log.info("泰州小蚕满减搜索【李苏福】返回: {} 家", tzLisufu != null ? tzLisufu.size() : 0);
            if (tzLisufu != null) {
                for (StoreInfo s : tzLisufu) {
                    log.info("  -> 泰州小蚕满减【李苏福】: name={}, price={}, rebate={}, type={}, left={}",
                            s.getName(), s.getPrice(), s.getRebatePrice(), s.getType(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("泰州小蚕满减搜索李苏福异常", e);
        }
    }

    @Test
    public void testFindManlingInPools() {
        log.info("========== 测试曼玲在满减池与比例池的存在性 ==========");
        // 1. 测试 StoreNameMatcher
        String n1 = "曼玲粥(春晖路店)";
        String n2 = "曼玲粥（春晖路店）";
        log.info("StoreNameMatcher sim: {}", StoreNameMatcher.calculateSimilarity(n1, n2));
        log.info("cleanName(n1)={}, cleanName(n2)={}", StoreNameMatcher.cleanName(n1), StoreNameMatcher.cleanName(n2));

        // 2. 检查两店不同括号的相似度
        String n3 = "曼玲粥";
        log.info("StoreNameMatcher(n1, n3): {}", StoreNameMatcher.calculateSimilarity(n1, n3));
    }
}
