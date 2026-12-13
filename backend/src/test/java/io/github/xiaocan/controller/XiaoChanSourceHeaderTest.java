package io.github.xiaocan.controller;

import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class XiaoChanSourceHeaderTest {
    @Test
    void bountyResponsePublishesAndConsumesItsOwnSource() throws Exception {
        XiaoChanController controller = new XiaoChanController();
        XiaoChanService service = mock(XiaoChanService.class);
        IgnoreStoreService ignored = mock(IgnoreStoreService.class);
        XcMeituanshangjinPageVO page = new XcMeituanshangjinPageVO();
        page.setStoreInfos(List.of());
        when(service.getXcMeituanshangjinPageVO(any())).thenReturn(page);
        when(service.consumeQuerySource()).thenReturn("snapshot");
        when(ignored.filterIgnored(any(), anyList())).thenAnswer(call -> call.getArgument(1));
        ReflectionTestUtils.setField(controller, "xiaoChanService", service);
        ReflectionTestUtils.setField(controller, "ignoreStoreService", ignored);
        ReflectionTestUtils.setField(controller, "locationService", mock(LocationService.class));
        ReflectionTestUtils.setField(controller, "userService", mock(UserService.class));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/api/xiaochan/mtsj").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(header().string("X-XC-Source", "snapshot"));
        verify(service).consumeQuerySource();
    }
}
