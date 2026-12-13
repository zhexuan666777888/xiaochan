package io.github.xiaocan.controller;

import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 歪麦（waimaimingtang）门店接口
 */
@RestController
@RequestMapping(value = "/api/wmmt")
public class WmmtController {

    @Resource
    private WmmtService wmmtService;
    @Resource
    private IgnoreStoreService ignoreStoreService;
    @Resource
    private UserService userService;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    /**
     * 歪麦门店列表（支持游标翻页）；屏蔽的门店对该用户不再出现
     */
    @PostMapping(value = "/shopList")
    public BaseResult<WmPageVO> getShopList(@RequestBody @Validated WmmtShopListDTO dto) {
        var location = locationService.getOwnedLocation(dto.getLocationId());
        if (location != null) {
            dto.setLongitude(location.getLongitude());
            dto.setLatitude(location.getLatitude());
            dto.setCityCode(location.getCityCode());
        }
        WmPageVO page = wmmtService.getShopList(dto);
        if (page != null && page.getStoreInfos() != null) {
            try {
                io.github.xiaocan.model.entity.UserEntity user = userService.getByCurrentRequest();
                page.setStoreInfos(ignoreStoreService.filterIgnored(user == null ? null : user.getId(), page.getStoreInfos()));
            } catch (Exception ignored) {
            }
        }
        return BaseResult.ok(page);
    }
}
