package io.github.xiaocan.model.vo;

import io.github.xiaocan.model.entity.UserEntity;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class UserVO {

    private Integer id;

    private String username;

    private String token;

    private String spt;

    public static UserVO fromEntity(UserEntity entity) {
        if (entity == null) {
            return null;
        }
        UserVO userVO = new UserVO();
        userVO.id = entity.getId();
        userVO.username = entity.getUsername();
        userVO.token = entity.getToken();
        userVO.spt = entity.getSpt();
        return userVO;
    }
}
