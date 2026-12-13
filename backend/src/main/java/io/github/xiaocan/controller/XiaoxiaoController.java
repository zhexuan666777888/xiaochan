package io.github.xiaocan.controller;

import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.XiaoxiaoShopListDTO;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 晓晓优选门店活动接口
 */
@Slf4j
@RestController
@RequestMapping(value = "/api/xiaoxiao")
public class XiaoxiaoController {

    @Value("${system.xiaoxiao.token:}")
    private String xiaoxiaoToken;

    /**
     * 行政区划代码兜底（如 320206）。晓晓列表接口实测不带 adCode 返回空列表，
     * 前端表单未携带时落此默认值（与 XiaoxiaoRatioAdapter 同源配置）。
     */
    @Value("${system.xiaoxiao.ad-code:320206}")
    private String xiaoxiaoAdCode;

    /** 跨用户回退开关（亲友模式默认开）：关闭后用户未配置晓晓 token 时不再借用机主的 token */
    @Value("${system.xiaoxiao-fallback-owner-token:true}")
    private boolean fallbackOwnerToken;

    @Resource
    private UserService userService;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    @Resource
    private StoreInventoryHistoryService storeInventoryHistoryService;
    @Resource
    private IgnoreStoreService ignoreStoreService;

    /**
     * 晓晓外卖活动列表（支持关键词搜索与分页游标）
     */
    @PostMapping(value = "/taskList")
    public BaseResult<XiaoxiaoHttp.XiaoxiaoPageVO> getTaskList(@RequestBody @Validated XiaoxiaoShopListDTO dto) {
        var location = locationService.getOwnedLocation(dto.getLocationId());
        if (location != null) {
            dto.setLongitude(location.getLongitude());
            dto.setLatitude(location.getLatitude());
            dto.setAdCode(String.valueOf(location.getCityCode()));
        }
        String token = null;
        try {
            UserEntity user = userService.getByCurrentRequest();
            if (user != null && StringUtils.isNotBlank(user.getXiaoxiaoToken())) {
                token = user.getXiaoxiaoToken();
            }
        } catch (Exception ignored) {
        }
        if (StringUtils.isBlank(token) && fallbackOwnerToken) {
            try {
                UserEntity u1 = userService.getById(1);
                if (u1 != null && StringUtils.isNotBlank(u1.getXiaoxiaoToken())) {
                    token = u1.getXiaoxiaoToken();
                }
            } catch (Exception ignored) {
            }
        }
        if (StringUtils.isBlank(token)) {
            token = xiaoxiaoToken;
        }

        if (StringUtils.isBlank(token)) {
            return BaseResult.error("未配置晓晓令牌：上游未登录时只返回模拟占位假数据。请点击右上角【设置】->【晓晓令牌】填入抓包得到的 xx-token！");
        }

        int page = dto.getPage() != null && dto.getPage() > 0 ? dto.getPage() : 1;
        int limit = dto.getPageSize() != null && dto.getPageSize() > 0 ? dto.getPageSize() : 10;

        XiaoxiaoHttp.XiaoxiaoPageVO vo = XiaoxiaoHttp.getTaskList(
                token,
                dto.getLatitude(),
                dto.getLongitude(),
                page,
                limit,
                dto.getName(),
                dto.getPagePvId(),
                dto.getRequestId(),
                StringUtils.isNotBlank(dto.getAdCode()) ? dto.getAdCode() : xiaoxiaoAdCode
        );

        if (vo != null && vo.getStoreInfos() != null && !vo.getStoreInfos().isEmpty()) {
            try {
                // 城市归属取本次请求实际使用的 adCode（行政区划编码）；
                // 位置归属取请求里的 locationId。两者写入库存表，供快照池精确隔离。
                Integer cityCode;
                try {
                    cityCode = Integer.parseInt(StringUtils.isNotBlank(dto.getAdCode())
                            ? dto.getAdCode() : xiaoxiaoAdCode);
                } catch (Exception e) {
                    cityCode = null;
                }
                storeInventoryHistoryService.insertBatch(vo.getStoreInfos(), cityCode, dto.getLocationId());
            } catch (Exception e) {
                log.warn("晓晓门店活动入库快照异常: {}", e.getMessage());
            }
        }
        // 屏蔽的门店对该用户不再出现（快照入库在过滤前做，保证库存曲线不缺样本）
        if (vo != null && vo.getStoreInfos() != null) {
            try {
                io.github.xiaocan.model.entity.UserEntity current = userService.getByCurrentRequest();
                vo.setStoreInfos(ignoreStoreService.filterIgnored(current == null ? null : current.getId(), vo.getStoreInfos()));
            } catch (Exception ignored) {
            }
        }

        return BaseResult.ok(vo);
    }
}
