package io.github.xiaocan.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * @author lyrric
 * @date 2026/8/6
 */
@Component
@ConfigurationProperties(prefix = "system")
public class SystemConfig {

    /**
     * 本机免登录模式。true（默认，本机开发）时空 token / default_local_token 落到机主(id=1)；
     * 公网部署必须设为 false（环境变量 AUTH_LOCAL_MODE=false），此时匿名请求一律 401 请先登录。
     */
    private boolean authLocalMode = true;

    /**
     * 晓晓 token 跨用户回退开关。true（默认）时亲友未配置晓晓 token 可借用机主(id=1)的查询；
     * 公开部署若不想让陌生人消耗机主的返利身份，设为 false。
     */
    private boolean xiaoxiaoFallbackOwnerToken = true;

    /**
     * webUrl，末尾不带 /
     */
    private String webUrl;

    /**
     * 小蚕渠道的静态参数（版本号 / UA）。上游若开始校验版本，改配置即可换新，
     * 不用再改代码重新打包。
     */
    private final Xiaochan xiaochan = new Xiaochan();

    /**
     * 允许跨域的来源模式。默认仅本机开发端口；
     * 若前后端分域部署（如前端挂在别的域名），在 application.yaml 配置追加。
     * 生产建议前后端同源，此时跨域配置不会生效。
     */
    private java.util.List<String> allowedOrigins = java.util.List.of("http://localhost:*", "http://127.0.0.1:*");

    public String getWebUrl() {
        return webUrl;
    }

    public void setWebUrl(String webUrl) {
        this.webUrl = webUrl;
    }

    public boolean isAuthLocalMode() {
        return authLocalMode;
    }

    public void setAuthLocalMode(boolean authLocalMode) {
        this.authLocalMode = authLocalMode;
    }

    public boolean isXiaoxiaoFallbackOwnerToken() {
        return xiaoxiaoFallbackOwnerToken;
    }

    public void setXiaoxiaoFallbackOwnerToken(boolean xiaoxiaoFallbackOwnerToken) {
        this.xiaoxiaoFallbackOwnerToken = xiaoxiaoFallbackOwnerToken;
    }

    public java.util.List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(java.util.List<String> allowedOrigins) {
        if (allowedOrigins != null && !allowedOrigins.isEmpty()) {
            this.allowedOrigins = allowedOrigins;
        }
    }

    public Xiaochan getXiaochan() {
        return xiaochan;
    }

    public static class Xiaochan {

        /** 小程序版本号（请求头 version / X-Version） */
        private String version = "3.21.6.81";

        /** 当前官方小程序页面来源；包版本更新后可通过配置调整。 */
        private String referer = "https://servicewechat.com/wx52ae177248081591/812/page-frame.html";

        public String getReferer() { return referer; }

        public void setReferer(String referer) { this.referer = referer; }

        /** 小程序请求 UA */
        private String userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf254173b) XWEB/19027";

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }

        /** 代理开关：若启用，小蚕上游请求将通过此代理发出（支持家庭住宅代理/软路由SOCKS5等） */
        private boolean proxyEnabled = false;

        /** 代理主机或 IP */
        private String proxyHost = "";

        /** 代理端口 */
        private int proxyPort = 0;

        /** 代理协议类型：HTTP 或 SOCKS */
        private String proxyType = "HTTP";

        public boolean isProxyEnabled() {
            return proxyEnabled;
        }

        public void setProxyEnabled(boolean proxyEnabled) {
            this.proxyEnabled = proxyEnabled;
        }

        public String getProxyHost() {
            return proxyHost;
        }

        public void setProxyHost(String proxyHost) {
            this.proxyHost = proxyHost;
        }

        public int getProxyPort() {
            return proxyPort;
        }

        public void setProxyPort(int proxyPort) {
            this.proxyPort = proxyPort;
        }

        public String getProxyType() {
            return proxyType;
        }

        public void setProxyType(String proxyType) {
            this.proxyType = proxyType;
        }
    }
}
