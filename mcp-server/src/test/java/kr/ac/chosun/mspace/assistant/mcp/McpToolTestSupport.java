package kr.ac.chosun.mspace.assistant.mcp;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 도구 통합 테스트 공통부: 가짜 코어(WireMock) + 진짜 MCP 클라이언트(공식 Java SDK, Streamable HTTP).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local") // 테스트는 로그인 대신 X-User-Id 헤더를 쓴다
public abstract class McpToolTestSupport {

    /**
     * 테스트 클래스 여러 개가 Spring 문맥 하나를 같이 쓴다(문맥 캐시). 그래서 가짜 코어도 JVM에 하나만 띄워
     * 주소가 바뀌지 않게 한다. 클래스마다 새로 띄우면 캐시된 문맥이 예전 포트를 불러 실패한다.
     */
    protected static final WireMockServer core = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        core.start();
    }

    @DynamicPropertySource
    static void coreUrl(DynamicPropertyRegistry registry) {
        registry.add("mspace.core.base-url", core::baseUrl);
        registry.add("mspace.core.timeout", () -> "1s");
        // 날씨 예보 서버도 같은 가짜 서버(/v1/forecast)로. 테스트끼리 결과가 섞이지 않게 기억해 두지 않는다
        // 서버 환경에 GWANGJU_BUS_KEY가 있어도 테스트는 가짜 Open-Meteo 응답을 쓰게 고정
        registry.add("mspace.campus.weather.provider", () -> "open-meteo");
        registry.add("mspace.campus.weather.base-url", core::baseUrl);
        registry.add("mspace.campus.weather.cache", () -> "0s");
        registry.add("mspace.campus.weather.timeout", () -> "1s");
        // 셔틀 시간표 (테스트용 가짜 시각. 실제 학교 시간표 아님)
        registry.add("mspace.campus.shuttle.routes[0].name", () -> "교내 순환");
        registry.add("mspace.campus.shuttle.routes[0].stop", () -> "IT융합대학 앞");
        registry.add("mspace.campus.shuttle.routes[0].departures", () -> "08:30,09:00,12:10,13:00,18:00");
        // 시내버스 도착: 가짜 키·정류장 하나(방향 하나)로 가짜 서버를 부른다 (실제 키 아님)
        registry.add("mspace.campus.city-bus.base-url", core::baseUrl);
        registry.add("mspace.campus.city-bus.service-key", () -> "test-key");
        registry.add("mspace.campus.city-bus.stops[0].name", () -> "조선대공과대학");
        registry.add("mspace.campus.city-bus.stops[0].aliases", () -> "공대,공과대학");
        registry.add("mspace.campus.city-bus.stops[0].sides[0].busstop-id", () -> "2873");
        registry.add("mspace.campus.city-bus.stops[0].sides[0].ars-id", () -> "1148");
        registry.add("mspace.campus.city-bus.stops[0].sides[0].toward", () -> "조선대");
        registry.add("mspace.campus.city-bus.cache", () -> "0s");
        registry.add("mspace.campus.city-bus.timeout", () -> "1s");
    }

    @LocalServerPort
    protected int port;

    private McpSyncClient client;

    @AfterEach
    void closeClient() {
        core.resetAll();
        if (client != null) {
            client.closeGracefully();
        }
    }

    protected McpSyncClient connect(Map<String, String> headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder();
        headers.forEach(request::header);
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .requestBuilder(request)
                .build();
        client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(5)).build();
        client.initialize();
        return client;
    }

    protected CallToolResult call(Map<String, String> headers, String tool, Map<String, Object> args) {
        return connect(headers).callTool(CallToolRequest.builder(tool).arguments(args).build());
    }

    protected static String text(CallToolResult result) {
        return ((TextContent) result.content().getFirst()).text();
    }
}
