package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.model.vo.QueryListVO;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.XiaoChanService;
import jakarta.annotation.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping(value = "/api/xiaochan")
public class XiaoChanController {

    @Resource
    private XiaoChanService xiaoChanService;
    @Resource
    private IgnoreStoreService ignoreStoreService;
    @Resource
    private UserService userService;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    private Integer currentUserId() {
        try {
            UserEntity user = userService.getByCurrentRequest();
            return user == null ? null : user.getId();
        } catch (Exception e) {
            return null;
        }
    }


    /**
     * 查询所有满减
     * <p>
     * 响应头 X-XC-Source 标记数据来源（live/cache/stale/fallback/snapshot/none），
     * 前端据此在页签顶部展示「上游受限，展示本地快照」类提示。
     *
     * @param queryListVO
     * @return
     */
    @PostMapping(value = "/query")
    public BaseResult<List<StoreInfo>> query(@RequestBody @Validated QueryListVO queryListVO,
                                             jakarta.servlet.http.HttpServletResponse httpResponse) {
        var location = locationService.getOwnedLocation(queryListVO.getLocationId());
        if (location != null) {
            queryListVO.setLongitude(location.getLongitude());
            queryListVO.setLatitude(location.getLatitude());
            queryListVO.setCityCode(location.getCityCode());
        }
        try {
            return BaseResult.ok(ignoreStoreService.filterIgnored(currentUserId(), xiaoChanService.query(queryListVO)));
        } finally {
            String source = xiaoChanService.consumeQuerySource();
            if (source != null) {
                httpResponse.setHeader("X-XC-Source", source);
            }
            if (location != null && (queryListVO.getName()==null || queryListVO.getName().isBlank())) {
                var view = xiaoChanService.snapshot(queryListVO.getCityCode(),queryListVO.getLongitude(),
                        queryListVO.getLatitude(),queryListVO.getLocationId());
                if (view != null && view.confirmedAt()>0) {
                    httpResponse.setHeader("X-XC-Confirmed-At", Long.toString(view.confirmedAt()));
                }
            }
        }
    }

    /**
     * 美团赏金
     *
     * @param dto
     * @return
     */
    @PostMapping(value = "/mtsj")
    public BaseResult<XcMeituanshangjinPageVO> getXcMeituanshangjinPageVO(@RequestBody @Validated XcMeituanshangjinDTO dto,
                                                                      jakarta.servlet.http.HttpServletResponse httpResponse) {
        var location = locationService.getOwnedLocation(dto.getLocationId());
        if (location != null) {
            dto.setLongitude(location.getLongitude());
            dto.setLatitude(location.getLatitude());
            dto.setCityCode(location.getCityCode());
        }
        try {
            XcMeituanshangjinPageVO page = xiaoChanService.getXcMeituanshangjinPageVO(dto);
            if (page != null && page.getStoreInfos() != null) {
                page.setStoreInfos(ignoreStoreService.filterIgnored(currentUserId(), page.getStoreInfos()));
            }
            return BaseResult.ok(page);
        } finally {
            String source = xiaoChanService.consumeQuerySource();
            if (source != null) httpResponse.setHeader("X-XC-Source", source);
        }
    }

    /**
     * 一键报名（领券）。
     * <p>
     * ⚠️ 后端<b>尚未接入</b>小蚕的报名接口 —— 前端按钮早就在调这个路径，但后端一直没有对应实现，
     * 于是点击只会得到 {@code NoResourceFoundException} → 前端弹「url路径不存在」，
     * 既看不懂也查不到。这里先让接口存在并返回明确原因，避免继续用 404 误导使用者和排障。
     *
     * @param promotionId 活动ID
     */
    @PostMapping(value = "/apply/{promotionId}")
    public BaseResult<Void> apply(@PathVariable String promotionId) {
        throw new BusinessException(
                "「一键报名」暂未接入小蚕上游报名接口（活动ID " + promotionId + "），请先在小蚕小程序内完成报名。");
    }

    /**
     * 忽略门店（真实现）：写入用户忽略名单，此后该门店在本平台列表、聚合搜索、
     * 叠加页与监控推送中一律不再出现。管理/解除见 /api/ignore/*。
     *
     * @param vo 门店信息（前端按 {@link io.github.xiaocan.model.vo.IgnoreStoreVO} 提交，storeId 即 uniqId）
     */
    @PostMapping(value = "/ignore")
    public BaseResult<Void> ignore(@RequestBody(required = false) io.github.xiaocan.model.vo.IgnoreStoreVO vo) {
        String uniqId = vo == null ? null : vo.getStoreId();
        if (uniqId == null || uniqId.isBlank()) {
            throw new BusinessException("缺少门店唯一标识，无法加入忽略名单");
        }
        UserEntity user = userService.getByCurrentRequest();
        if (user == null) {
            throw new BusinessException("用户未登录，无法使用忽略名单");
        }
        ignoreStoreService.add(user.getId(), uniqId.trim(), vo.getStoreName());
        return BaseResult.ok(null);
    }

}
