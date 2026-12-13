package io.github.xiaocan.controller;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.TypeReference;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.LocationDTO;
import io.github.xiaocan.model.vo.AddressVO;
import io.github.xiaocan.model.vo.CityCodeVO;
import io.github.xiaocan.model.vo.LocationVO;
import io.github.xiaocan.model.vo.RegionItemVO;
import io.github.xiaocan.service.LocationService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping(value = "/api/location")
@Validated
public class LocationController {

    @Resource
    private LocationService locationService;

    /**
     * 新增地址
     * @return 新增结果，包含地址ID
     */
    @PostMapping
    public BaseResult<Integer> add(@Valid @RequestBody LocationDTO dto) {
        Integer id = locationService.add(dto);
        return BaseResult.ok(id);

    }

    /**
     * 修改地址
     * @param id 地址ID
     * @return 修改结果
     */
    @PutMapping("/{id}")
    public BaseResult<Void> update(@PathVariable @NotBlank(message = "地址ID不能为空") String id,
                                   @Valid @RequestBody LocationDTO dto) {
        locationService.update(id, dto);
        return BaseResult.ok();
    }

    /**
     * 删除地址
     * @param id 地址ID
     * @return 删除结果
     */
    @DeleteMapping("/{id}")
    public BaseResult<String> delete(@PathVariable @NotBlank(message = "地址ID不能为空") String id) {
        locationService.delete(id);
        return BaseResult.ok();
    }

    /**
     * 查询所有地址
     * @return 地址列表
     */
    @GetMapping
    public BaseResult<List<LocationVO>> getAll() {
        return BaseResult.ok(locationService.getAll());
    }
    /**
     * 搜索地址
     * @param keyword
     * @param cityCode
     * @return
     */
    @GetMapping(value = "/searchAddress")
    public BaseResult<List<AddressVO>> searchAddress(@RequestParam String keyword, @RequestParam Integer cityCode){
        return BaseResult.ok(XiaochanHttp.searchAddress(cityCode, keyword));
    }

    /**
     * 逆地理编码：GPS 坐标 -> 地址（前端「定位当前位置」按钮）。
     * cityCode 仅作 x-City 头占位（探针实证不影响结果），前端传当前选中/默认码即可；
     * 解析失败返回 data=null，前端退化为「我的位置 + 坐标」。
     */
    @GetMapping(value = "/reverseGeocode")
    public BaseResult<AddressVO> reverseGeocode(@RequestParam String latitude,
                                                @RequestParam String longitude,
                                                @RequestParam(required = false) Integer cityCode) {
        return BaseResult.ok(XiaochanHttp.reverseGeocode(latitude, longitude, cityCode));
    }

    /**
     * IP 定位兜底（免授权）：本站为 HTTP，Chrome/Edge 会直接拒绝浏览器定位 API，
     * 前端精确定位失败时退到这里，按客户端网络 IP 解析城市级位置（市中心坐标 + adcode）。
     * 同 IP 成功结果缓存 1 小时、失败缓存 5 分钟（上游为共享免费配额，且城市级结果短期不变）。
     */
    @GetMapping(value = "/ipLocate")
    public BaseResult<AddressVO> ipLocate(HttpServletRequest request) {
        String ip = resolveClientIp(request);
        if (ip == null) {
            return BaseResult.ok(null);
        }
        long now = System.currentTimeMillis();
        IpCache cached = IP_CACHE.get(ip);
        if (cached != null && now - cached.at() < (cached.vo() != null ? IP_CACHE_TTL_MS : IP_FAIL_TTL_MS)) {
            return BaseResult.ok(cached.vo());
        }
        AddressVO vo = XiaochanHttp.ipLocate(ip, null);
        IP_CACHE.put(ip, new IpCache(vo, now));
        return BaseResult.ok(vo);
    }

    private static final long IP_CACHE_TTL_MS = 60 * 60_000L;
    private static final long IP_FAIL_TTL_MS = 5 * 60_000L;
    /** key=客户端IP；vo 为 null 表示上游失败（短缓存防打穿） */
    private record IpCache(AddressVO vo, long at) {}

    private static final java.util.concurrent.ConcurrentHashMap<String, IpCache> IP_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 取真实客户端 IP：nginx 已用 $remote_addr 覆盖写入 X-Real-IP（客户端伪造不了），
     * 未走 nginx 的本机直连场景退化取 XFF 第一段 / TCP 对端地址。
     */
    private static String resolveClientIp(HttpServletRequest request) {
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) {
            return real.trim();
        }
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
    /**
     * 获取行政区划代码
     */
    @GetMapping(value = "/cityCode")
    public BaseResult<List<CityCodeVO>> getCityCode() throws IOException {
        String json = readCityCode();
        List<CityCodeVO> data = JSONObject.parseObject(json, new TypeReference<List<CityCodeVO>>() {
        });
        return BaseResult.ok(data);
    }

    /**
     * 搜索省市区（扁平化列表，按key模糊匹配）
     * @param key 搜索关键字
     * @return 匹配的省市区列表
     */
    @GetMapping(value = "/searchRegion")
    public BaseResult<List<RegionItemVO>> searchRegion(@RequestParam(required = false, defaultValue = "") String key) throws IOException {
        String json = readCityCode();
        List<CityCodeVO> tree = JSONObject.parseObject(json, new TypeReference<List<CityCodeVO>>() {
        });
        List<RegionItemVO> allItems = flattenRegion(tree);
        if (key == null || key.trim().isEmpty()) {
            return BaseResult.ok(allItems.size() > 10 ? allItems.subList(0, 10) : allItems);
        }
        String lowerKey = key.trim().toLowerCase();
        List<RegionItemVO> filtered = allItems.stream()
                .filter(item -> item.getName().toLowerCase().contains(lowerKey))
                .limit(10)
                .collect(Collectors.toList());
        return BaseResult.ok(filtered);
    }

    /**
     * 将省市区树形结构扁平化为列表
     */
    private List<RegionItemVO> flattenRegion(List<CityCodeVO> provinces) {
        List<RegionItemVO> result = new ArrayList<>();
        if (provinces == null) return result;
        for (CityCodeVO province : provinces) {
            if (province.getChild() == null || province.getChild().isEmpty()) {
                result.add(new RegionItemVO(province.getName(), province.getCode()));
                continue;
            }
            for (CityCodeVO city : province.getChild()) {
                if (city.getChild() == null || city.getChild().isEmpty()) {
                    result.add(new RegionItemVO(province.getName() + " " + city.getName(), city.getCode()));
                    continue;
                }
                for (CityCodeVO district : city.getChild()) {
                    String name = province.getName() + " " + city.getName() + " " + district.getName();
                    result.add(new RegionItemVO(name, district.getCode()));
                }
            }
        }
        return result;
    }

    private String readCityCode() throws IOException {
        ClassPathResource resource = new ClassPathResource("city-code.json");
        return StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
    }

}
