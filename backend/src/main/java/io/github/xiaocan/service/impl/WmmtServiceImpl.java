package io.github.xiaocan.service.impl;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.constant.StoreConstant;
import io.github.xiaocan.http.WmmtHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.FavoriteStoreService;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 歪麦（waimaimingtang）门店服务实现
 */
@Service
@Slf4j
public class WmmtServiceImpl implements WmmtService {

    @jakarta.annotation.PostConstruct
    public void init() {
        try {
            WmmtHttp.checkAndFetchKeys();
        } catch (Exception e) {
            log.warn("歪麦密钥预热提示: {}", e.getMessage());
        }
    }

    /**
     * 无坐标可依据时的兜底城市（沿用小程序的默认城市）
     */
    private static final String DEFAULT_CITY = "长沙市";

    /**
     * 城市中心点表，用于按经纬度推导 city。
     * 覆盖主流一二线核心城市及经济带，避免偏远或异地直接跳至默认城市。
     */
    private static final String[][] CITY_CENTERS = {
            {"北京市", "116.40", "39.90"},
            {"上海市", "121.47", "31.23"},
            {"广州市", "113.26", "23.13"},
            {"深圳市", "114.05", "22.54"},
            {"杭州市", "120.16", "30.27"},
            {"南京市", "118.80", "32.06"},
            {"苏州市", "120.62", "31.32"},
            {"无锡市", "120.31", "31.60"},
            {"常州市", "119.97", "31.81"},
            {"泰州市", "119.92", "32.46"},
            {"镇江市", "119.45", "32.20"},
            {"扬州市", "119.42", "32.39"},
            {"南通市", "120.86", "32.01"},
            {"徐州市", "117.18", "34.27"},
            {"宁波市", "121.55", "29.87"},
            {"合肥市", "117.28", "31.86"},
            {"武汉市", "114.30", "30.59"},
            {"长沙市", "112.94", "28.23"},
            {"湘潭市", "112.94", "27.83"},
            {"南昌市", "115.89", "28.68"},
            {"成都市", "104.06", "30.67"},
            {"重庆市", "106.55", "29.56"},
            {"西安市", "108.95", "34.27"},
            {"郑州市", "113.66", "34.75"},
            {"洛阳市", "112.45", "34.62"},
            {"济南市", "117.00", "36.65"},
            {"青岛市", "120.38", "36.07"},
            {"天津市", "117.20", "39.13"},
            {"沈阳市", "123.43", "41.80"},
            {"福州市", "119.30", "26.08"},
            {"厦门市", "118.10", "24.46"},
            {"昆明市", "102.71", "25.04"},
            {"贵阳市", "106.71", "26.57"},
    };

    /** 就近匹配的最大容忍距离（度，约 2.5 度覆盖地级市半径） */
    private static final double CITY_MATCH_RADIUS = 2.5;

    /**
     * 歪麦 token 失效标记：userId -> 最近一次 4000010「请登录」的错误信息。
     * <p>
     * 只在「已配置 token」时才标记——匿名请求碰到的 4000010 是常态，不算失效。
     * 标记在内存中（重启后由首次失败重新标记），调用成功即清除，供「歪麦令牌」状态与
     * 顶部提示条使用，让"token 过期了"当天就能被看见，而不是等用户发现歪麦没数据再回头排查。
     */
    private final java.util.Map<Integer, String> waimaiAuthErrors = new java.util.concurrent.ConcurrentHashMap<>();


    @Resource
    private StoreInventoryHistoryService storeInventoryHistoryService;

    @Resource
    private UserService userService;

    @Resource
    private FavoriteStoreService favoriteStoreService;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    @Override
    public WmPageVO getShopList(WmmtShopListDTO dto) {
        UserEntity currentUser = null;
        try {
            currentUser = userService.getByCurrentRequest();
        } catch (Exception ignored) {
        }
        Integer userId = currentUser != null ? currentUser.getId() : null;
        String waimaiToken = currentUser != null ? currentUser.getWaimaiToken() : null;
        if (org.apache.commons.lang3.StringUtils.isBlank(waimaiToken)) {
            UserEntity owner = userService.getById(1);
            if (owner != null && org.apache.commons.lang3.StringUtils.isNotBlank(owner.getWaimaiToken())) {
                waimaiToken = owner.getWaimaiToken();
            }
        }
        WmPageVO vo;
        try {
            vo = getShopList(waimaiToken, dto);
        } catch (BusinessException e) {
            recordAuthErrorIfTokenIssue(userId, waimaiToken, e);
            throw e;
        }
        if (userId != null) {
            waimaiAuthErrors.remove(userId);
            if (dto.getLocationId() != null && vo.getStoreInfos() != null) {
                favoriteStoreService.fillFavoriteIds(vo.getStoreInfos(), userId, dto.getLocationId());
            }
        }
        return vo;
    }

    /** 已配置 token 的用户碰到上游「请登录」时记录失效标记；匿名请求的同类错误不算失效 */
    private void recordAuthErrorIfTokenIssue(Integer userId, String waimaiToken, Exception e) {
        if (userId == null || org.apache.commons.lang3.StringUtils.isBlank(waimaiToken)) {
            return;
        }
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.contains("4000010") || msg.contains("请登录")) {
            waimaiAuthErrors.put(userId, msg);
            log.warn("歪麦 token 已失效（上游返回请登录），将在状态栏提示用户重新获取 userId:{}", userId);
        }
    }

    @Override
    public String getWaimaiAuthError(Integer userId) {
        if (userId == null) {
            return null;
        }
        return waimaiAuthErrors.get(userId);
    }

    /**
     * 获取歪麦门店列表，使用指定的歪麦token
     *
     * @param waimaiToken 歪麦token
     * @param dto         请求参数
     * @return 门店列表 + 下一页游标
     */
    public WmPageVO getShopList(String waimaiToken, WmmtShopListDTO dto) {
        if (org.apache.commons.lang3.StringUtils.isBlank(dto.getLongitude()) && dto.getLocationId() != null && locationService != null) {
            try {
                LocationEntity loc = locationService.getById(dto.getLocationId());
                if (loc != null) {
                    dto.setLongitude(loc.getLongitude());
                    dto.setLatitude(loc.getLatitude());
                }
            } catch (Exception ignored) {}
        }
        if (org.apache.commons.lang3.StringUtils.isBlank(waimaiToken)) {
            // 歪麦对未登录请求会间歇性返回 code=4000010「请登录」，导致整个渠道静默贡献 0 条。
            // 这里显式告警，避免"某个平台整条链路挂了却毫无痕迹"。
            log.warn("歪麦 token 未配置(user.waimai_token 为空)，本次为匿名请求，可能被上游要求登录而返回空数据");
        }
        String city = null;
        Integer locCityCode = null;
        if (dto.getLocationId() != null && locationService != null) {
            try {
                LocationEntity loc = locationService.getById(dto.getLocationId());
                if (loc != null) {
                    locCityCode = loc.getCityCode();
                    if (loc.getCityCode() != null) {
                        String cityName = io.github.xiaocan.utils.CityCodeUtil.getCityName(loc.getCityCode());
                        if (cityName != null) {
                            city = cityName;
                        }
                    }
                    if (city == null && org.apache.commons.lang3.StringUtils.isNotBlank(loc.getAddress())) {
                        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\\p{IsHan}]{2,6}市)").matcher(loc.getAddress());
                        if (m.find()) {
                            city = m.group(1);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (city == null) {
            city = resolveCityName(dto.getLongitude(), dto.getLatitude());
        }
        if (locCityCode == null) {
            locCityCode = dto.getCityCode() != null
                    ? dto.getCityCode()
                    : io.github.xiaocan.service.impl.XiaoChanServiceImpl.resolveCityCode(
                            null, dto.getLongitude(), dto.getLatitude());
        }
        // 关键词搜索不走上游 shopName 过滤：实测其匹配语义不可靠（2026-09-26，惠山坐标，
        // "美滋滋/熊/烤肉"能命中，而"饺子/米线/塔斯汀"明明有名字含该词的门店却返回 0），
        // 改为拉多页浏览池后本地 contains 过滤，与"小蚕满减"页签的关键词回退同思路。
        if (org.apache.commons.lang3.StringUtils.isNotBlank(dto.getName())) {
            return searchByPool(waimaiToken, dto, city, locCityCode);
        }
        WmPageVO vo = WmmtHttp.getShopList(waimaiToken, city, dto);
        if (vo.getStoreInfos() != null && !vo.getStoreInfos().isEmpty()) {
            storeInventoryHistoryService.insertBatch(vo.getStoreInfos(), locCityCode, dto.getLocationId());
        }
        return vo;
    }

    /** 歪麦关键词搜索的浏览池翻页数（每页约 30 个门店/60 条活动，3 页足够覆盖周边，再多会拖慢搜索） */
    private static final int SEARCH_POOL_PAGES = 3;

    /** 翻页间隔，降低被风控概率 */
    private static final long SEARCH_PAGE_INTERVAL_MS = 200L;

    /**
     * 关键词搜索：拉 {@value SEARCH_POOL_PAGES} 页浏览池（不带 shopName，用游标翻页），
     * 再按店名 contains 过滤。搜索结果一次性返回（scrollPageData 置空，前端视为无下一页）。
     */
    private WmPageVO searchByPool(String waimaiToken, WmmtShopListDTO dto, String city, Integer cityCode) {
        String keyword = dto.getName().trim();
        List<StoreInfo> pool = new ArrayList<>();
        Object scrollPageData = null;
        for (int page = 0; page < SEARCH_POOL_PAGES; page++) {
            WmmtShopListDTO pageDto = new WmmtShopListDTO();
            pageDto.setLongitude(dto.getLongitude());
            pageDto.setLatitude(dto.getLatitude());
            pageDto.setScrollPageData(scrollPageData);
            WmPageVO pageVO;
            try {
                pageVO = WmmtHttp.getShopList(waimaiToken, city, pageDto);
            } catch (BusinessException e) {
                // 「请登录」是确定性的 token 失效，不是页面抖动，必须上抛，
                // 否则逐页容错会把失效吞掉、外层的失效标记永远记不上
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.contains("4000010") || msg.contains("请登录")) {
                    throw e;
                }
                log.warn("歪麦搜索浏览池第 {} 页拉取失败，保留已获取的 {} 条: {}", page + 1, pool.size(), e.getMessage());
                break;
            } catch (Exception e) {
                // 逐页容错：某页失败保留已获取的数据，不让一次抖动丢掉整池
                log.warn("歪麦搜索浏览池第 {} 页拉取失败，保留已获取的 {} 条: {}", page + 1, pool.size(), e.getMessage());
                break;
            }
            if (pageVO == null || pageVO.getStoreInfos() == null || pageVO.getStoreInfos().isEmpty()) {
                break;
            }
            pool.addAll(pageVO.getStoreInfos());
            if (pageVO.getScrollPageData() == null) {
                break;
            }
            scrollPageData = pageVO.getScrollPageData();
            if (page > 0) {
                try {
                    Thread.sleep(SEARCH_PAGE_INTERVAL_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        List<StoreInfo> filtered = pool.stream()
                .filter(s -> s.getName() != null && s.getName().contains(keyword))
                .toList();

        WmPageVO result = new WmPageVO();
        result.setStoreInfos(filtered);
        result.setScrollPageData(null);
        if (!filtered.isEmpty()) {
            try {
                storeInventoryHistoryService.insertBatch(filtered, cityCode, dto.getLocationId());
            } catch (Exception ignored) {
            }
        }
        log.info("歪麦关键词搜索[{}]: 浏览池 {} 条 -> 命中 {} 条", keyword, pool.size(), filtered.size());
        return result;
    }

    /**
     * 按经纬度就近推导城市名（供歪麦 city 参数与请求头使用）。
     */
    static String resolveCityName(String longitude, String latitude) {
        try {
            double lng = Double.parseDouble(longitude);
            double lat = Double.parseDouble(latitude);
            String best = null;
            double bestDist = Double.MAX_VALUE;
            for (String[] c : CITY_CENTERS) {
                double dlng = lng - Double.parseDouble(c[1]);
                double dlat = lat - Double.parseDouble(c[2]);
                double dist = Math.sqrt(dlng * dlng + dlat * dlat);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = c[0];
                }
            }
            if (best != null && bestDist <= CITY_MATCH_RADIUS) {
                return best;
            }
        } catch (Exception ignored) {
        }
        return DEFAULT_CITY;
    }

    @Override
    public List<StoreInfo> fetchWmStoreInfos(StoreTypeEnum storeType, LocationEntity location, String keyword) {
        if (location == null || location.getUserId() == null) {
            return Collections.emptyList();
        }
        UserEntity user = userService.getById(location.getUserId());
        if (user == null) {
            return Collections.emptyList();
        }
        String waimaiToken = user.getWaimaiToken();
        WmmtShopListDTO dto = new WmmtShopListDTO();
        dto.setName(keyword);
        dto.setLocationId(location.getId());
        dto.setLatitude(location.getLatitude());
        dto.setLongitude(location.getLongitude());
        List<StoreInfo> storeInfos = new ArrayList<>();
        try {
            for (int i = 0; i < 100; i++) {
                WmPageVO vo = getShopList(waimaiToken, dto);
                if (vo.getStoreInfos() == null || vo.getStoreInfos().isEmpty()) {
                    break;
                }
                storeInfos.addAll(vo.getStoreInfos());
                if (storeInfos.size() >= StoreConstant.MAX_SIZE) {
                    break;
                }
                if (!hasNext(vo.getStoreInfos())) {
                    break;
                }
                if (vo.getScrollPageData() == null) {
                    break;
                }
                dto.setScrollPageData(vo.getScrollPageData());
            }
        } catch (BusinessException e) {
            // 监控任务里的歪麦调用失败同样要记失效标记（用户往往不开着页面，提示条靠任务失败后才刷得出来）
            recordAuthErrorIfTokenIssue(user.getId(), waimaiToken, e);
            throw e;
        }
        waimaiAuthErrors.remove(user.getId());
        return storeInfos.stream()
                .filter(storeInfo -> storeInfo.getStoreTypeEnum() == storeType)
                .toList();
    }

    private boolean hasNext(List<StoreInfo> list) {
        long overDistanceCount = list.stream()
                //距离解析失败为null时按0处理
                .filter(t -> (t.getDistance() == null ? 0 : t.getDistance()) > StoreConstant.MAX_DISTANCE)
                .count();
        //排除距离为0或null的数据
        long validCount = list.stream()
                .filter(t -> t.getDistance() != null && t.getDistance() > 0)
                .count();
        //有一半的店距离超过MAX_DISTANCE，则不再查找下一页
        return overDistanceCount <= (validCount / 2);
    }
}
