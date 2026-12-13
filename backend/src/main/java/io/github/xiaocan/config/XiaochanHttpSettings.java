package io.github.xiaocan.config;

import io.github.xiaocan.http.XiaochanHttp;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 把 SystemConfig 里可配置的小蚕渠道参数（version / UA）注入到全静态的
 * {@link XiaochanHttp}。上游开始校验版本时改 application.yaml 即可，无需改代码。
 */
@Component
public class XiaochanHttpSettings {

    @Resource
    private SystemConfig systemConfig;

    @PostConstruct
    public void apply() {
        if (systemConfig.getXiaochan() == null) {
            return;
        }
        XiaochanHttp.setVersion(systemConfig.getXiaochan().getVersion());
        XiaochanHttp.setReferer(systemConfig.getXiaochan().getReferer());
        XiaochanHttp.setUserAgent(systemConfig.getXiaochan().getUserAgent());
        XiaochanHttp.setProxy(
                systemConfig.getXiaochan().isProxyEnabled(),
                systemConfig.getXiaochan().getProxyHost(),
                systemConfig.getXiaochan().getProxyPort(),
                systemConfig.getXiaochan().getProxyType()
        );
    }
}
