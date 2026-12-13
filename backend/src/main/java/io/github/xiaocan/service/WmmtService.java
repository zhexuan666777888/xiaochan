package io.github.xiaocan.service;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.WmPageVO;

import java.util.List;

/**
 * 歪麦（waimaimingtang）门店服务
 */
public interface WmmtService {

    /**
     * 获取歪麦门店列表（支持游标翻页）
     *
     * @param dto 请求参数
     * @return 门店列表 + 下一页游标
     */
    WmPageVO getShopList(WmmtShopListDTO dto);

    /**
     * 获取歪麦门店列表，使用指定的歪麦token
     *
     * @param waimaiToken 歪麦token
     * @param dto         请求参数
     * @return 门店列表 + 下一页游标
     */
    WmPageVO getShopList(String waimaiToken, WmmtShopListDTO dto);

    /**
     * 获取歪麦门店活动信息，列表混合了满减和美团赏金，按门店类型过滤
     *
     * @param keyword 门店名模糊搜索，为空时拉取全量列表
     */
    List<StoreInfo> fetchWmStoreInfos(StoreTypeEnum storeType, LocationEntity location, String keyword);

    /**
     * 查询指定用户的歪麦 token 是否已被上游判定失效。
     * <p>
     * 失效指：已配置 token 的情况下，最近一次歪麦调用返回 code=4000010「请登录」。
     * 返回失效原因，null 表示正常（或未配置 token——匿名时的 4000010 属于常态，不算失效）。
     * 标记保存在内存中，服务重启后由首次失败重新标记；调用成功会自动清除。
     */
    String getWaimaiAuthError(Integer userId);
}
