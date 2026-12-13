package io.github.xiaocan.controller;

import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.vo.StoreCompareVO;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 双平台活动比价 Controller
 */
@RestController
@RequestMapping("/api/compare")
public class StoreCompareController {

    @Resource
    private StoreCompareService storeCompareService;
    @Resource
    private IgnoreStoreService ignoreStoreService;
    @Resource
    private UserService userService;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    private void resolveLocation(StoreCompareQueryDTO dto) {
        var location = locationService.getOwnedLocation(dto.getLocationId());
        if (location != null) {
            dto.setLongitude(location.getLongitude());
            dto.setLatitude(location.getLatitude());
            dto.setCityCode(location.getCityCode());
            dto.setCityName(null);
        }
    }

    private Integer currentUserId() {
        try {
            io.github.xiaocan.model.entity.UserEntity user = userService.getByCurrentRequest();
            return user == null ? null : user.getId();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 查询双平台活动比价列表
     */
    @PostMapping("/stores")
    public BaseResult<List<StoreCompareVO>> compareStores(@RequestBody StoreCompareQueryDTO queryDTO) {
        resolveLocation(queryDTO);
        List<StoreCompareVO> result = storeCompareService.compareStores(queryDTO);
        return BaseResult.ok(ignoreStoreService.filterIgnored(currentUserId(), result,
                vo -> vo.getXiaochanActivities(), vo -> vo.getMeituanActivities()));
    }

    /**
     * 挖掘【小蚕实付满返 + 外部平台按比例返】叠加套利 / 0元吃机会列表
     */
    /**
     * 实时池状态（渠道健康条）：叠加页展示各渠道贡献条数；缓存未热返回 null
     */
    @GetMapping("/pool-status")
    public BaseResult<io.github.xiaocan.model.vo.PoolStatusVO> poolStatus(
            @RequestParam(required = false) String longitude,
            @RequestParam(required = false) String latitude,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) Integer cityCode) {
        StoreCompareQueryDTO query = new StoreCompareQueryDTO();
        query.setLocationId(locationId);
        query.setLongitude(longitude);
        query.setLatitude(latitude);
        query.setCityCode(cityCode);
        resolveLocation(query);
        return BaseResult.ok(storeCompareService.getPoolStatus(query.getLongitude(), query.getLatitude(), keyword,
                query.getLocationId(), query.getCityCode()));
    }

    @PostMapping("/stack-rebate")
    public BaseResult<List<io.github.xiaocan.model.vo.StackRebateVO>> compareStackRebate(@RequestBody StoreCompareQueryDTO queryDTO) {
        resolveLocation(queryDTO);
        List<io.github.xiaocan.model.vo.StackRebateVO> result = storeCompareService.findStackRebateOpportunities(queryDTO);
        return BaseResult.ok(ignoreStoreService.filterIgnored(currentUserId(), result,
                vo -> vo.getXiaochanStore() == null ? null : List.of(vo.getXiaochanStore()),
                vo -> vo.getRatioStore() == null ? null : List.of(vo.getRatioStore())));
    }
}
