package io.github.xiaocan.service;

import io.github.xiaocan.model.dto.LocationDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaocan.model.vo.LocationVO;

import java.util.List;

public interface LocationService extends IService<LocationEntity> {

    /** 请求指定地址时必须属于当前用户；未指定地址返回 null。 */
    LocationEntity getOwnedLocation(Long id);

    /**
     * 新增地址
     * @param locationDTO 地址信息
     * @return 地址ID
     */
    Integer add(LocationDTO locationDTO);

    /**
     * 修改地址
     * @param id 地址ID
     * @param locationDTO 地址信息
     */
    void update(String id, LocationDTO locationDTO);

    /**
     * 删除地址
     * @param id 地址ID
     * @return 是否成功
     */
    void delete(String id);

    /**
     * 查询所有地址
     * @return 地址列表
     */
    List<LocationVO> getAll();
}
