package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.model.dto.LocationDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.LocationVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;

@Service
@Slf4j
public class LocationServiceImpl extends ServiceImpl<LocationMapper, LocationEntity> implements LocationService {

    @Resource
    private UserService userService;
    @Resource
    private MonitoryConfigService monitoryConfigService;

    @Override
    public LocationEntity getOwnedLocation(Long id) {
        if (id == null) return null;
        UserEntity user = userService.getByCurrentRequest();
        LocationEntity location = getById(id);
        if (location == null) throw new BusinessException("地址不存在，请重新选择");
        if (user == null || user.getId() == null || !user.getId().equals(location.getUserId())) {
            throw new BusinessException("无权访问该地址");
        }
        return location;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Integer add(LocationDTO locationDTO) {
        if (locationDTO.getAddress() == null || locationDTO.getAddress().trim().isEmpty()) {
            locationDTO.setAddress(locationDTO.getName());
        }
        if (locationDTO.getName() == null || locationDTO.getName().trim().isEmpty()) {
            locationDTO.setName(locationDTO.getAddress());
        }

        // 获取当前登录用户
        UserEntity currentUser = userService.getByCurrentRequest();
        // 将DTO转换为Entity
        LocationEntity locationEntity = new LocationEntity();
        BeanUtils.copyProperties(locationDTO, locationEntity);
        locationEntity.setUserId(currentUser.getId());

        // 保存地址
        boolean saved = this.save(locationEntity);
        if (!saved) {
            throw new BusinessException("新增地址失败");
        }

        return locationEntity.getId().intValue();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(String id, LocationDTO locationDTO) {
        if (locationDTO.getAddress() == null || locationDTO.getAddress().trim().isEmpty()) {
            locationDTO.setAddress(locationDTO.getName());
        }
        if (locationDTO.getName() == null || locationDTO.getName().trim().isEmpty()) {
            locationDTO.setName(locationDTO.getAddress());
        }

        UserEntity currentUser = userService.getByCurrentRequest();

        LocationEntity location = this.getById(id);
        if (location == null) {
            throw new BusinessException("地址不存在");
        }
        // 权限校验：只能修改自己的地址
        if (location.getUserId() == null || !location.getUserId().equals(currentUser.getId())) {
            throw new BusinessException("无权修改该地址");
        }

        // 只覆盖允许修改的字段，避免把 userId / id 等改坏
        location.setName(locationDTO.getName());
        location.setAddress(locationDTO.getAddress());
        location.setCityCode(locationDTO.getCityCode());
        if (locationDTO.getLatitude() != null) {
            location.setLatitude(locationDTO.getLatitude());
        }
        if (locationDTO.getLongitude() != null) {
            location.setLongitude(locationDTO.getLongitude());
        }

        if (!this.updateById(location)) {
            throw new BusinessException("修改地址失败");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        // 获取当前登录用户
        UserEntity currentUser = userService.getByCurrentRequest();


        // 查询地址是否存在
        LocationEntity location = this.getById(id);
        if (location == null) {
            throw new BusinessException( "地址不存在");
        }

        // 权限校验：只能删除自己的地址
        if (location.getUserId() == null || !location.getUserId().equals(currentUser.getId())) {
            throw new BusinessException("无权删除该地址");
        }
        // 该地址被其他用户的监控配置引用时不允许删除，避免误删别人的监控
        monitoryConfigService.deleteByLocationId(Long.parseLong(id));
        // 删除地址
        this.removeById(id);
    }



    @Override
    public List<LocationVO> getAll() {
        // 获取当前登录用户
        UserEntity currentUser = userService.getByCurrentRequest();

        // 查询当前用户的所有地址
        LambdaQueryWrapper<LocationEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LocationEntity::getUserId, currentUser.getId());
        List<LocationEntity> list = this.list(wrapper);
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        return list.stream()
                .map(entity->{
                    LocationVO vo = new LocationVO();
                    BeanUtils.copyProperties(entity, vo);
                    return vo;
                }).toList();
    }
}
