package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import org.apache.http.HttpEntity;
import org.apache.http.StatusLine;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.conn.DnsResolver;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.message.BasicHeader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ImageProxyControllerSecurityTest {

    // Numeric literals are parsed locally; all HTTP clients and hostname DNS lookups are mocked.
    private static final String PUBLIC_URL = "https://93.184.216.34/logo.png";
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    private final ImageProxyController controller = new ImageProxyController();
    private CloseableHttpResponse response;
    private HttpEntity entity;
    private StatusLine statusLine;
    private HttpClientBuilder clientBuilder;
    private CloseableHttpClient client;
    private DnsResolver connectionResolver;
    private Runnable beforeConnect;
    private MockedStatic<HttpClients> httpClients;

    @BeforeEach
    void setUp() throws Exception {
        beforeConnect = () -> { };
        client = mock(CloseableHttpClient.class);
        clientBuilder = mock(HttpClientBuilder.class);
        response = mock(CloseableHttpResponse.class);
        entity = mock(HttpEntity.class);
        statusLine = mock(StatusLine.class);
        doReturn(clientBuilder).when(clientBuilder).setDefaultRequestConfig(any(RequestConfig.class));
        doReturn(clientBuilder).when(clientBuilder).disableRedirectHandling();
        doAnswer(invocation -> {
            connectionResolver = invocation.getArgument(0);
            return clientBuilder;
        }).when(clientBuilder).setDnsResolver(any(DnsResolver.class));
        when(clientBuilder.build()).thenReturn(client);
        when(client.execute(any(HttpUriRequest.class))).thenAnswer(invocation -> {
            beforeConnect.run();
            HttpUriRequest outgoing = invocation.getArgument(0);
            connectionResolver.resolve(outgoing.getURI().getHost());
            return response;
        });
        when(response.getStatusLine()).thenReturn(statusLine);
        when(statusLine.getStatusCode()).thenReturn(200);
        when(response.getEntity()).thenReturn(entity);
        when(entity.getContent()).thenAnswer(invocation -> new ByteArrayInputStream(PNG));
        httpClients = mockStatic(HttpClients.class);
        httpClients.when(HttpClients::custom).thenReturn(clientBuilder);
    }

    @AfterEach
    void tearDown() {
        httpClients.close();
    }

    @Test
    void readsUpstreamAsStreamBeforeApplyingSizeLimit() throws Exception {
        ResponseEntity<byte[]> result = controller.proxy(PUBLIC_URL);

        assertArrayEquals(PNG, result.getBody());
        verify(entity).getContent();
        verify(response).close();
        verify(client).close();
    }

    @Test
    void explicitlyDisablesAutomaticRedirects() {
        controller.proxy(PUBLIC_URL);

        verify(clientBuilder).disableRedirectHandling();
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void rejectsRedirectResponsesWithoutReadingTheirBody(int status) throws Exception {
        when(statusLine.getStatusCode()).thenReturn(status);

        assertThrows(BusinessException.class, () -> controller.proxy(PUBLIC_URL));

        verify(entity, never()).getContent();
        verify(response).close();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://[fc00::1]/logo.png",
            "http://[fdff:ffff::1]/logo.png",
            "http://127.0.0.1/logo.png",
            "http://10.0.0.1/logo.png",
            "http://169.254.169.254/logo.png",
            "http://[::1]/logo.png",
            "http://[fe80::1]/logo.png"
    })
    void rejectsPrivateLiteralBeforeReadingResponse(String url) throws Exception {
        assertThrows(BusinessException.class, () -> controller.proxy(url));

        verify(entity, never()).getContent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/svg+xml", "image/png", "text/html"})
    void rejectsSvgPayloadRegardlessOfDeclaredMimeType(String contentType) throws Exception {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        when(entity.getContentType()).thenReturn(new BasicHeader("Content-Type", contentType));
        when(entity.getContent()).thenReturn(new ByteArrayInputStream(svg));

        assertThrows(BusinessException.class, () -> controller.proxy(PUBLIC_URL));

        verify(response).close();
    }

    @ParameterizedTest
    @MethodSource("bitmapFormats")
    void supportsKnownBitmapSignatures(byte[] bitmap, String mediaType) throws Exception {
        when(entity.getContentType()).thenReturn(new BasicHeader("Content-Type", mediaType));
        when(entity.getContent()).thenReturn(new ByteArrayInputStream(bitmap));

        ResponseEntity<byte[]> result = controller.proxy(PUBLIC_URL);

        assertEquals(MediaType.parseMediaType(mediaType), result.getHeaders().getContentType());
        assertArrayEquals(bitmap, result.getBody());
    }

    @Test
    void derivesSafeMimeTypeFromBytesAndDisablesSniffing() {
        when(entity.getContentType()).thenReturn(new BasicHeader("Content-Type", "image/svg+xml"));

        ResponseEntity<byte[]> result = controller.proxy(PUBLIC_URL);

        assertEquals(MediaType.IMAGE_PNG, result.getHeaders().getContentType());
        assertEquals("nosniff", result.getHeaders().getFirst("X-Content-Type-Options"));
    }

    @Test
    void rejectsUnknownPayloadEvenWhenHeaderClaimsImage() throws Exception {
        when(entity.getContent()).thenReturn(new ByteArrayInputStream("not an image".getBytes(StandardCharsets.UTF_8)));

        assertThrows(BusinessException.class, () -> controller.proxy(PUBLIC_URL));
    }

    @Test
    void stopsReadingAfterSizeLimitPlusOneByteAndClosesResources() throws Exception {
        CountingStream stream = new CountingStream();
        when(entity.getContent()).thenReturn(stream);

        BusinessException error = assertThrows(BusinessException.class, () -> controller.proxy(PUBLIC_URL));

        assertTrue(error.getMessage().contains("大小限制"));
        assertEquals(MAX_IMAGE_BYTES + 1, stream.bytesRead);
        assertTrue(stream.closed);
        ArgumentCaptor<HttpUriRequest> outgoing = ArgumentCaptor.forClass(HttpUriRequest.class);
        verify(client).execute(outgoing.capture());
        assertTrue(outgoing.getValue().isAborted(), "Closing a partial response must not drain its remaining body");
        verify(response).close();
    }

    @Test
    void acceptsBitmapExactlyAtSizeLimit() throws Exception {
        byte[] bitmap = Arrays.copyOf(PNG, MAX_IMAGE_BYTES);
        when(entity.getContent()).thenReturn(new ByteArrayInputStream(bitmap));

        assertEquals(MAX_IMAGE_BYTES, controller.proxy(PUBLIC_URL).getBody().length);
    }

    @Test
    void preservesUpstreamErrorStatusWithoutReadingBody() throws Exception {
        when(statusLine.getStatusCode()).thenReturn(404);

        assertEquals(404, controller.proxy(PUBLIC_URL).getStatusCode().value());
        verify(entity, never()).getContent();
        verify(response).close();
    }

    @Test
    void rejectsDnsRebindingAtConnectionTime() throws Exception {
        InetAddress publicAddress = InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34});
        InetAddress privateAddress = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        AtomicReference<InetAddress[]> dnsAnswer = new AtomicReference<>(new InetAddress[]{publicAddress});
        beforeConnect = () -> dnsAnswer.set(new InetAddress[]{privateAddress});
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("cdn.example")).thenAnswer(invocation -> dnsAnswer.get());

            assertThrows(BusinessException.class, () -> controller.proxy("https://cdn.example/logo.png"));

            verify(entity, never()).getContent();
        }
    }

    @Test
    void passesTheSameValidatedAddressObjectsToTheConnection() throws Exception {
        controller.proxy(PUBLIC_URL);
        assertNotNull(connectionResolver, "The actual connection must use the validating DNS resolver");
        InetAddress[] answer = {InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("cdn.example")).thenReturn(answer);

            assertSame(answer, connectionResolver.resolve("cdn.example"));
            dns.verify(() -> InetAddress.getAllByName("cdn.example"), times(1));
        }
    }

    @Test
    void validatesEveryAddressReturnedAtConnectionTime() throws Exception {
        InetAddress publicAddress = InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34});
        InetAddress privateAddress = InetAddress.getByAddress(new byte[]{10, 0, 0, 1});
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("cdn.example"))
                    .thenReturn(new InetAddress[]{publicAddress, privateAddress});

            assertThrows(BusinessException.class, () -> controller.proxy("https://cdn.example/logo.png"));

            assertNotNull(connectionResolver, "Check each IP at the actual connection boundary");
            verify(entity, never()).getContent();
        }
    }

    private static Stream<Arguments> bitmapFormats() {
        return Stream.of(
                Arguments.of(PNG, "image/png"),
                Arguments.of(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0}, "image/jpeg"),
                Arguments.of("GIF87a".getBytes(StandardCharsets.US_ASCII), "image/gif"),
                Arguments.of("GIF89a".getBytes(StandardCharsets.US_ASCII), "image/gif"),
                Arguments.of(new byte[]{'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B', 'P'}, "image/webp")
        );
    }

    private static class CountingStream extends InputStream {
        int bytesRead;
        boolean closed;

        @Override
        public int read() {
            bytesRead++;
            return 0;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            Arrays.fill(buffer, offset, offset + length, (byte) 0);
            bytesRead += length;
            return length;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
