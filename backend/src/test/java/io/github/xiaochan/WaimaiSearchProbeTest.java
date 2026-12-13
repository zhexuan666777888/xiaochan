package io.github.xiaochan;

import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.FavoriteStoreService;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.impl.WmmtServiceImpl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

/**
 * 只读探针：验证歪麦关键词搜索（浏览池 + 本地 contains 过滤）。
 * <p>
 * 背景（2026-09-26）：上游 getShopList 的 shopName 过滤语义不可靠——实测"美滋滋/熊/烤肉"
 * 能命中，而"饺子/米线/塔斯汀"明明有名字含该词的门店却返回 0。修复改为拉 3 页浏览池
 * 后本地 contains 过滤。本探针直连上游验证修复效果，只读不写库（insertBatch 已 mock）。
 */
@Disabled("直连上游、消耗配额，仅在需要重新验证歪麦搜索时手动运行")
class WaimaiSearchProbeTest {

    @Test
    void probe() {
        WmmtServiceImpl service = new WmmtServiceImpl();

        UserService userService = Mockito.mock(UserService.class);
        UserEntity user = new UserEntity();
        user.setId(1);
        user.setWaimaiToken(null); // 匿名请求（当前线上也是匿名）
        Mockito.when(userService.getByCurrentRequest()).thenReturn(user);
        Mockito.when(userService.getById(Mockito.anyInt())).thenReturn(user);

        StoreInventoryHistoryService inventoryService = Mockito.mock(StoreInventoryHistoryService.class);
        FavoriteStoreService favoriteStoreService = Mockito.mock(FavoriteStoreService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "userService", userService);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "storeInventoryHistoryService", inventoryService);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "favoriteStoreService", favoriteStoreService);

        // 无锡惠山（嘉利华府庄园），附近有「塔斯汀·中国汉堡（无锡惠山万达店）」（歪麦比例返）
        for (String keyword : new String[]{"塔斯汀", "饺子", "米线"}) {
            WmmtShopListDTO dto = new WmmtShopListDTO();
            dto.setLongitude("120.310853");
            dto.setLatitude("31.66395");
            dto.setName(keyword);
            WmPageVO vo = service.getShopList(dto);
            List<?> infos = vo == null || vo.getStoreInfos() == null ? List.of() : vo.getStoreInfos();
            List<String> names = infos.stream()
                    .map(s -> ((io.github.xiaocan.model.StoreInfo) s).getName())
                    .distinct()
                    .limit(6)
                    .toList();
            System.out.println("歪麦搜索[" + keyword + "] 命中 " + infos.size() + " 条: " + names);
            Assertions.assertFalse(infos.isEmpty(), "搜索[" + keyword + "]不应再返回空（浏览池里存在名字含该词的门店）");
        }
    }
}
