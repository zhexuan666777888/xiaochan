package io.github.xiaocan.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("`user`")
public class UserEntity {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private String token;

    private String spt;

    /**
     * 歪麦token
     */
    private String waimaiToken;

    /**
     * 晓晓token (xx-token)
     */
    private String xiaoxiaoToken;

    /**
     * 账号密码登录的用户名（唯一；老 SPT 注册账号为 null）
     */
    private String username;

    /**
     * 密码哈希（BCrypt，永不明文存储）
     */
    private String passwordHash;

}
