package io.github.xiaocan.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户忽略名单：被屏蔽的门店不再出现在该用户的各平台列表、聚合搜索、
 * 叠加页与监控推送里。uniqId 各平台全局稳定，按 用户+门店 唯一。
 */
@Data
@TableName("ignored_store")
public class IgnoredStoreEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户ID
     */
    private Integer userId;

    /**
     * 门店唯一标识（StoreInfo.uniqId）
     */
    private String uniqId;

    /**
     * 门店名称（仅用于管理界面展示）
     */
    private String name;

    /**
     * 屏蔽时间
     */
    private LocalDateTime createTime;

}
