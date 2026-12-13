package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.entity.IgnoredStoreEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 忽略名单（屏蔽门店）接口。
 * <p>
 * 屏蔽的门店在该用户的各平台列表、聚合搜索、叠加页与监控推送中一律不再出现。
 */
@RestController
@RequestMapping("/api/ignore")
public class IgnoreStoreController {

    @Resource
    private IgnoreStoreService ignoreStoreService;
    @Resource
    private UserService userService;

    @GetMapping("/list")
    public BaseResult<List<IgnoredStoreEntity>> list() {
        UserEntity user = userService.getByCurrentRequest();
        return BaseResult.ok(ignoreStoreService.listByUser(user == null ? null : user.getId()));
    }

    @PostMapping("/add")
    public BaseResult<Void> add(@RequestBody Map<String, String> body) {
        String uniqId = body == null ? null : body.get("uniqId");
        String name = body == null ? null : body.get("name");
        if (StringUtils.isBlank(uniqId)) {
            throw new BusinessException("缺少门店唯一标识 uniqId");
        }
        UserEntity user = userService.getByCurrentRequest();
        if (user == null) {
            throw new BusinessException("用户未登录");
        }
        ignoreStoreService.add(user.getId(), uniqId.trim(), name);
        return BaseResult.ok(null);
    }

    @PostMapping("/remove")
    public BaseResult<Void> remove(@RequestBody Map<String, Object> body) {
        Object idObj = body == null ? null : body.get("id");
        if (idObj == null) {
            throw new BusinessException("缺少记录 id");
        }
        UserEntity user = userService.getByCurrentRequest();
        if (user == null) {
            throw new BusinessException("用户未登录");
        }
        Long id = Long.valueOf(String.valueOf(idObj));
        if (!ignoreStoreService.remove(user.getId(), id)) {
            throw new BusinessException("记录不存在或已解除屏蔽");
        }
        return BaseResult.ok(null);
    }
}
