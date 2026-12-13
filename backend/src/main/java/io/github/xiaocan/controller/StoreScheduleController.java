package io.github.xiaocan.controller;

import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.vo.StoreScheduleProfileVO;
import io.github.xiaocan.service.StoreScheduleAnalysisService;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

/**
 * 门店放单规律与抢单预测 Controller
 */
@RestController
@RequestMapping("/api/schedule")
public class StoreScheduleController {

    @Resource
    private StoreScheduleAnalysisService storeScheduleAnalysisService;
    @Resource
    private io.github.xiaocan.service.StoreInventoryHistoryService inventory;

    /**
     * 获取指定门店的历史放单规律画像与预测
     *
     * @param uniqueId 门店唯一标识
     * @param days     统计历史天数（默认 7 天）
     */
    @GetMapping("/profile/{uniqueId}")
    public BaseResult<StoreScheduleProfileVO> getStoreScheduleProfile(
            @PathVariable("uniqueId") String uniqueId,
            @RequestParam(value = "days", defaultValue = "7") int days,
            @RequestParam(required=false) Long locationId,
            @RequestParam(required=false) io.github.xiaocan.model.enums.StoreTypeEnum storeType) {
        var scope=inventory.ownedScope(uniqueId,locationId,storeType);
        StoreScheduleProfileVO profileVO = storeScheduleAnalysisService.analyzeScheduleProfile(uniqueId, days, scope);
        return BaseResult.ok(profileVO);
    }
}
