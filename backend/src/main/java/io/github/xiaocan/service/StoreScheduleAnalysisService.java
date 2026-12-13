package io.github.xiaocan.service;

import io.github.xiaocan.model.vo.StoreScheduleProfileVO;

/**
 * 门店放单规律与抢单时间预测分析服务
 */
public interface StoreScheduleAnalysisService {

    /**
     * 根据门店历史库存数据，分析其放单规律与预测每日开抢时间
     *
     * @param uniqueId 门店唯一标识
     * @param days     分析最近多少天（默认 7 天）
     * @return 门店放单画像与预测结果
     */
    StoreScheduleProfileVO analyzeScheduleProfile(String uniqueId, int days, io.github.xiaocan.model.InventoryScope scope);
}
