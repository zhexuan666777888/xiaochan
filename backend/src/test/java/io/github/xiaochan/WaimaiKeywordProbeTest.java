package io.github.xiaochan;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.WmmtService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * 钉死歪麦「常态为空」的取值条件。
 */
@Disabled("直连上游、消耗配额，仅在需要重新确认歪麦接口语义时手动运行")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.task.scheduling.enabled=false"
})
class WaimaiKeywordProbeTest {

    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";

    @Resource
    private WmmtService wmmtService;

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_wmprobe.txt"), true, StandardCharsets.UTF_8);

        Object[] keywords = {"__NULL__", "", " ", "炒菜", "万香渝", "店"};
        for (Object k : keywords) {
            String label = "__NULL__".equals(k) ? "null" : "[" + k + "]";
            String kw = "__NULL__".equals(k) ? null : (String) k;
            WmmtShopListDTO dto = new WmmtShopListDTO();
            dto.setLongitude(LON);
            dto.setLatitude(LAT);
            dto.setName(kw);
            try {
                WmPageVO vo = wmmtService.getShopList(dto);
                int n = vo == null || vo.getStoreInfos() == null ? -1 : vo.getStoreInfos().size();
                log("keyword=" + label + " → storeInfos=" + n
                        + ", scrollPageData=" + (vo == null ? "null" : String.valueOf(vo.getScrollPageData() != null)));
                if (n > 0) {
                    long mj = vo.getStoreInfos().stream()
                            .filter(s -> s.getStoreTypeEnum() == io.github.xiaocan.model.enums.StoreTypeEnum.WM_MANJIAN).count();
                    long sj = vo.getStoreInfos().stream()
                            .filter(s -> s.getStoreTypeEnum() == io.github.xiaocan.model.enums.StoreTypeEnum.WM_MTSJ).count();
                    log("        满减=" + mj + ", 赏金=" + sj);
                    vo.getStoreInfos().stream().map(StoreInfo::getName).distinct().limit(8)
                            .forEach(x -> log("        · " + x));
                }
            } catch (Exception e) {
                Throwable t = e;
                while (t.getCause() != null) t = t.getCause();
                log("keyword=" + label + " → 异常: " + t.getMessage());
            }
            Thread.sleep(700);
        }
        log("### 结束");
        out.close();
    }
}
