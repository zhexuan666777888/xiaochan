package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * 图片中转接口
 * 用于代理第三方图片（如歪麦门店 logo），规避防盗链/跨域问题
 */
@Slf4j
@RestController
@RequestMapping(value = "/api/image")
public class ImageProxyController {

    /**
     * 中转接口路径，供业务层拼接 icon 使用
     */
    public static final String PROXY_PATH = "/api/image/proxy?url=";

    private static final String USER_AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 MicroMessenger/8.0.49";

    /** 单张图片大小上限（5MB），防止恶意大图打进堆 */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    private java.net.URI parseImageUri(String url) {
        java.net.URI uri;
        try {
            uri = new java.net.URI(url);
        } catch (Exception e) {
            throw new BusinessException("非法的图片地址");
        }
        if (StringUtils.isBlank(uri.getHost())) {
            throw new BusinessException("非法的图片地址");
        }
        return uri;
    }

    /** 校验实际连接使用的解析结果，避免域名在预检后重新解析到内网。 */
    private java.net.InetAddress[] resolveSafeRemoteHost(String host) {
        java.net.InetAddress[] addresses;
        try {
            addresses = java.net.InetAddress.getAllByName(host);
        } catch (Exception e) {
            throw new BusinessException("图片地址无法解析");
        }
        for (java.net.InetAddress addr : addresses) {
            byte[] bytes = addr.getAddress();
            boolean uniqueLocalIpv6 = bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()
                    || addr.isAnyLocalAddress() || addr.isMulticastAddress() || uniqueLocalIpv6) {
                throw new BusinessException("不允许访问内网地址");
            }
        }
        return addresses;
    }

    /**
     * 图片中转
     *
     * @param url 原始图片地址（http/https）
     * @return 图片二进制流
     */
    @GetMapping(value = "/proxy")
    public ResponseEntity<byte[]> proxy(@RequestParam("url") String url) {
        if (StringUtils.isBlank(url) || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new BusinessException("非法的图片地址");
        }
        HttpGet request = new HttpGet(parseImageUri(url));
        request.setHeader("User-Agent", USER_AGENT);
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectTimeout(10000)
                .setConnectionRequestTimeout(10000)
                .setSocketTimeout(10000)
                .build();
        try (CloseableHttpClient client = HttpClients.custom()
                .setDnsResolver(this::resolveSafeRemoteHost)
                .disableRedirectHandling()
                .setDefaultRequestConfig(requestConfig)
                .build();
             CloseableHttpResponse response = client.execute(request)) {
            int status = response.getStatusLine().getStatusCode();
            if (status >= 300 && status < 400) {
                throw new BusinessException("不支持重定向的图片地址");
            }
            if (status < 200 || status >= 300) {
                log.warn("图片中转失败, url: {}, 状态码: {}", url, status);
                return ResponseEntity.status(status).build();
            }
            HttpEntity entity = response.getEntity();
            if (entity == null) {
                throw new BusinessException("图片内容为空");
            }
            byte[] body;
            try (java.io.InputStream in = entity.getContent()) {
                try {
                    body = in.readNBytes(MAX_IMAGE_BYTES + 1);
                } finally {
                    // 不复用连接；在关闭部分读取的流前中止请求，避免 close 继续排空超大正文。
                    request.abort();
                }
                if (body.length > MAX_IMAGE_BYTES) {
                    throw new BusinessException("图片超过大小限制");
                }
            } catch (BusinessException e) {
                throw e;
            }
            MediaType mediaType = detectBitmapType(body);
            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .header("X-Content-Type-Options", "nosniff")
                    .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                    .body(body);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("图片中转异常, url: {}", url, e);
            throw new BusinessException("图片中转异常: " + e.getMessage());
        }
    }

    /** 仅接受常见位图签名，不信任上游声明的 Content-Type。 */
    private MediaType detectBitmapType(byte[] body) {
        if (matchesSignature(body, 0, 0x89, 'P', 'N', 'G', 13, 10, 26, 10)) {
            return MediaType.IMAGE_PNG;
        }
        if (matchesSignature(body, 0, 0xff, 0xd8, 0xff)) {
            return MediaType.IMAGE_JPEG;
        }
        if (matchesSignature(body, 0, 'G', 'I', 'F', '8', '7', 'a')
                || matchesSignature(body, 0, 'G', 'I', 'F', '8', '9', 'a')) {
            return MediaType.IMAGE_GIF;
        }
        if (matchesSignature(body, 0, 'R', 'I', 'F', 'F')
                && matchesSignature(body, 8, 'W', 'E', 'B', 'P')) {
            return MediaType.parseMediaType("image/webp");
        }
        throw new BusinessException("仅支持 PNG、JPEG、GIF、WebP 位图");
    }

    private boolean matchesSignature(byte[] body, int offset, int... signature) {
        if (body.length < offset + signature.length) {
            return false;
        }
        for (int index = 0; index < signature.length; index++) {
            if ((body[offset + index] & 0xff) != signature[index]) {
                return false;
            }
        }
        return true;
    }
}
