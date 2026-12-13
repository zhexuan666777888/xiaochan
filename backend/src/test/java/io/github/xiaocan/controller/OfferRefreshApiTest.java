package io.github.xiaocan.controller;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.XiaoChanService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import java.util.*;
import java.math.BigDecimal;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={
        "spring.task.scheduling.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:observations;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;NON_KEYWORDS=USER",
        "system.auth-local-mode=false", "logging.level.root=WARN"})
class OfferRefreshApiTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.github.xiaocan.service.WmmtService wmmtService;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired XiaoChanService xc;
    private MockMvc mvc;
    private static final String session = UUID.randomUUID().toString();

    @BeforeEach void start() {
        mvc=MockMvcBuilders.webAppContextSetup(context).build();
        db.update("merge into \u0060user\u0060 (id,token) key(id) values (881,?)",session);
        db.update("merge into location(id,user_id,name,address,longitude,latitude,city_code) key(id) values (888,881,'家','家','119.92','32.46',321200),(889,882,'异地','异地','119.92','32.46',321200)");
        db.update("merge into monitor_config(id,user_id,location_id,type,start_hour,end_hour,weeks,interval_minutes,status) key(id) values (881,881,888,'STACK_REBATE',0,24,'1,2,3,4,5,6,7',20,'ENABLE')");
    }

    @Test void chartsAndPredictionsCannotJoinDifferentCitiesAccountsPlatformsOrTiers() throws Exception {
        var now=java.time.LocalDate.now().atTime(9,0);
        String insert="insert into store_inventory_history (location_id,city_code,store_type,unique_id,sku_id,name,sku_name,inventory,create_time)"
                + " values (?,?,?,'chart-fixture','overlap','测试轻食',?,?,?)";
        db.update(insert,888L,321200,"XC_MANJIAN","满20返8",0,now);
        db.update(insert,889L,321200,"XC_MANJIAN","满20返8",19,now.plusMinutes(1));
        db.update(insert,888L,320206,"XC_MANJIAN","满20返8",21,now.plusMinutes(2));
        db.update(insert,888L,321200,"WM_MANJIAN","满20返8",25,now.plusMinutes(3));
        db.update(insert,888L,321200,"XC_MANJIAN","满25返8",27,now.plusMinutes(4));
        db.update(insert,888L,321200,"XC_MANJIAN","满20返8",4,now.plusMinutes(5));
        var scope="?locationId=888&storeType=XC_MANJIAN";
        mvc.perform(get("/api/store-inventory-history/chart-fixture"+scope).header("token",session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(3));
        mvc.perform(get("/api/schedule/profile/chart-fixture"+scope).header("token",session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalRestockCount").value(1));
        mvc.perform(get("/api/store-inventory-history/chart-fixture?locationId=889").header("token",session))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/schedule/profile/chart-fixture?locationId=889").header("token",session))
                .andExpect(status().isBadRequest());
    }

    @Test void modePersistsOnlyForAnOwnedLocationAndDoesNotTouchTheReminder() throws Exception {
        mvc.perform(get("/api/refresh/status?locationId=888")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/refresh/status?locationId=889").header("token",session)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/refresh/mode").header("token",session).contentType("application/json")
                .content("{\"locationId\":889,\"mode\":\"ACTIVE\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/refresh/mode").header("token",session).contentType("application/json")
                .content("{\"locationId\":888,\"mode\":\"INVALID\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/refresh/mode").header("token",session).contentType("application/json")
                .content("{\"locationId\":888,\"mode\":\"ACTIVE\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.listMinutes").value(2)).andExpect(jsonPath("$.data.active").value(true));
        mvc.perform(get("/api/refresh/status?locationId=888").header("token",session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mode").value("ACTIVE")).andExpect(jsonPath("$.data.storage").doesNotExist())
                .andExpect(jsonPath("$.data.windows[0].intervalMinutes").value(20))
                .andExpect(jsonPath("$.data.plan.favoriteMinutes").value(1));
        mvc.perform(post("/api/refresh/mode").header("token",session).contentType("application/json")
                .content("{\"locationId\":888,\"mode\":\"OFF\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test void localUpdateReplacesBothVisiblePagesTogetherWithoutAdditionalExternalPages() throws Exception {
        db.update("merge into location(id,user_id,name,address,longitude,latitude,city_code) key(id) values (890,881,'办公','办公','119.92','32.46',321200)");
        var rows = java.util.stream.IntStream.range(0,26).mapToObj(i -> StoreInfo.builder().name("轻食"+i)
                .uniqId("page"+i).type(1).storeTypeEnum(StoreTypeEnum.XC_MANJIAN)
                .price(BigDecimal.valueOf(22)).rebatePrice(BigDecimal.TEN).distance(400+i).leftNumber(2).build()).toList();
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt())).thenReturn(rows,List.of());
            xc.getList(321200,"119.92","32.46",300,890L);
            http.clearInvocations();
            mvc.perform(post("/api/xiaochan/query").header("token",session).contentType("application/json")
                    .content("{\"locationId\":890,\"localOnly\":true,\"pageSize\":10,\"visiblePages\":2}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(20))
                    .andExpect(jsonPath("$.data[19].uniqId").value("page19"));
            http.verifyNoInteractions();
        }
    }

    @Test void capabilityConfirmedTimeAndLocalOnlyAreConsistentAcrossEndpoints() throws Exception {
        var row=StoreInfo.builder().name("模拟轻食").uniqId("T1").type(1).storeTypeEnum(StoreTypeEnum.XC_MANJIAN)
                .price(BigDecimal.valueOf(19)).rebatePrice(BigDecimal.TEN).distance(780).leftNumber(3).build();
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt())).thenReturn(List.of(row));
            xc.getList(321200,"119.92","32.46",300,888L);
            long confirmed=xc.snapshot(321200,"119.92","32.46",888L).confirmedAt();
            http.clearInvocations();
            mvc.perform(post("/api/xiaochan/query").header("token",session).contentType("application/json")
                    .content("{\"locationId\":888,\"localOnly\":true}")).andExpect(status().isOk())
                    .andExpect(header().string("X-XC-Refresh","1"))
                    .andExpect(header().string("X-XC-Confirmed-At",String.valueOf(confirmed)))
                    .andExpect(jsonPath("$.data[0].leftNumber").value(3))
                    .andExpect(jsonPath("$.data[0].historical").value(false))
                    .andExpect(jsonPath("$.data[0].readStartedAt").doesNotExist());
            mvc.perform(post("/api/compare/stack-rebate").header("token",session).contentType("application/json")
                    .content("{\"locationId\":888,\"localOnly\":true}")).andExpect(status().isOk())
                    .andExpect(header().string("X-XC-Refresh","1"));
            mvc.perform(get("/api/refresh/status?locationId=888").header("token",session)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.confirmedAt").value(confirmed));
            http.verify(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()),never());
            http.verify(()->XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()),never());
        }
    }
}
