package io.github.xiaocan.service;

import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.vo.StoreCompareVO;

import java.util.List;

/**
 * 跨平台商户活动比价服务
 */
public interface StoreCompareService {

    /**
     * 查询并对比小蚕与美团/歪麦的活动数据
     *
     * @param queryDTO 查询参数
     * @return 比价列表（包含双平台重合店铺和各自的活动详情）
     */
    List<StoreCompareVO> compareStores(StoreCompareQueryDTO queryDTO);

    /**
     * 挖掘【小蚕实付满返 + 外部平台按比例返】的叠加套利与0元吃霸王餐机会
     *
     * @param queryDTO 查询参数
     * @return 叠加套利列表（按净成本从低到高排序）
     */
    List<io.github.xiaocan.model.vo.StackRebateVO> findStackRebateOpportunities(StoreCompareQueryDTO queryDTO);

    /**
     * 查询指定坐标的实时池状态（渠道健康条）：
     * 各池的条数与比例返侧各平台的贡献条数。缓存未热（本次未拉取过）时对应字段为 null，
     * 前端据此隐藏而不是显示 0，避免把"还没拉过"误读成"渠道挂了"。
     */
    io.github.xiaocan.model.vo.PoolStatusVO getPoolStatus(String longitude, String latitude, String keyword);

    /** 按当前用户、已保存位置与城市查询对应实时池，避免同坐标的不同用户混用。 */
    io.github.xiaocan.model.vo.PoolStatusVO getPoolStatus(String longitude, String latitude, String keyword,
                                                       Long locationId, Integer cityCode);
}
