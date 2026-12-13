package io.github.xiaocan.service;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.vo.QueryListVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;

import java.util.List;


public interface XiaoChanService {


    /**
     * 获取列表
     *
     * @param cityCode cityCode
     * @param longitude 经度
     * @param latitude 纬度
     * @param maxSize  最大数量，因为小蚕并不是按照距离排序返回的，有时候中间会穿插一些距离比较远的活动，所以这里限制一下数量
     * @return 列表
     */
    List<StoreInfo> getList(Integer cityCode, String longitude, String latitude, int maxSize);

    /**
     * 获取列表（带 locationId，用于上游 WAF 拦截时能准确关联历史推送）
     */
    List<StoreInfo> getList(Integer cityCode, String longitude, String latitude, int maxSize, Long locationId);

    /**
     * 获取列表、分页方式
     *
     * @param cityCode cityCode
     * @param longitude 经度
     * @param latitude 纬度
     * @param offset  offset
     * @return 列表
     */
    List<StoreInfo> getListByOffset(Integer cityCode, String longitude, String latitude, int offset);

    /**
     * 获取列表
     * <p>
     * 只返回15个结果、不分页
     * @param keyword   关键字
     * @param cityCode  cityCode
     * @param longitude 经度
     * @param latitude  纬度
     * @return 列表
     */
    List<StoreInfo> searchList(String keyword, Integer cityCode, String longitude, String latitude);

    /**
     * 获取列表（带 locationId，用于上游 WAF 拦截时能准确关联历史推送和位置隔离）
     */
    default List<StoreInfo> searchList(String keyword, Integer cityCode, String longitude, String latitude, Long locationId) {
        return searchList(keyword, cityCode, longitude, latitude);
    }


    /**
     * 查询
     * @param queryListVO
     * @return
     */

    List<StoreInfo> query(QueryListVO queryListVO);

    /**
     * 获取美团赏金页面数据
     * @param dto
     * @return
     */
    XcMeituanshangjinPageVO getXcMeituanshangjinPageVO(XcMeituanshangjinDTO dto);

    /**
     * 取出并清空最近一次 query() 的数据来源标记，供响应头 X-XC-Source 透出：
     * live / search / cache / stale / fallback（实时搜索兜底）/ snapshot（本地快照兜底）/ none。
     * 前端据此展示「上游受限，展示本地快照」类提示。
     */
    String consumeQuerySource();

    /** 仅限本进程已经确认过的该地址收藏店，历史表不参与放单判断。 */
    default List<StoreInfo> confirmedShop(io.github.xiaocan.model.entity.LocationEntity address,
                                          String uniqueId, Integer platform) {
        return List.of();
    }

    /** 仅读取本机已确认的状态，绝不发起渠道请求。 */
    default io.github.xiaocan.model.vo.XcSnapshot snapshot(Integer city, String longitude, String latitude, Long locationId) {
        return null;
    }
}
