package io.github.xiaocan.model.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
@TableName("location")
public class LocationDTO {

    /**
     * id
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 标识，如：公司
     */
    @NotBlank(message = "地址名称不能为空")
    private String name;

    /**
     * 地址
     */
    private String address;

    /**
     * 城市区编码
     */
    @NotNull(message = "城市编码不能为空")
    private Integer cityCode;

    /**
     * 纬度
     */
    @NotBlank(message = "纬度不能为空")
    private String latitude;

    /**
     * 经度
     */
    @NotBlank(message = "经度不能为空")
    private String longitude;


}
