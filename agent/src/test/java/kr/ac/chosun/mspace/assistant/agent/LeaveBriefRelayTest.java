package kr.ac.chosun.mspace.assistant.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 나갈 때 안내 화면 API: 학생 헤더와 at·mode만 mcp-server /api/campus/leave-brief로 넘기고, 모델은 거치지 않는다 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class LeaveBriefRelayTest {

    static final WireMockServer mcpServer = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        mcpServer.start();
    }

    @DynamicPropertySource
    static void mcpServerUrl(DynamicPropertyRegistry registry) {
        registry.add("mspace.agent.mcp-server-url", mcpServer::baseUrl);
    }

    @LocalServerPort
    int port;

    @AfterEach
    void reset() {
        mcpServer.resetAll();
    }

    HttpResponse<String> send(String query, Map<String, String> headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/agent/leave-brief" + query));
        headers.forEach(request::header);
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    @DisplayName("at(+09:00 포함)·mode·stop을 인코딩해 그대로 넘기고, 다른 쿼리는 버리고, 답은 캐시하지 않게")
    void relays() throws Exception {
        // given
        mcpServer.stubFor(get(urlPathEqualTo("/api/campus/leave-brief"))
                .willReturn(okJson("{\"mode\":\"LEAVE\",\"message\":\"본관 순환 셔틀은 7분 뒤(17:15)에 와요.\"}")));

        // when
        HttpResponse<String> response = send("?at=2026-11-16T17:08:00%2B09:00&mode=LEAVE&stop=%EA%B3%B5%EB%8C%80%20%EC%95%9E&evil=1", Map.of("X-User-Id", "1"));

        // then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("17:15");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        mcpServer.verify(getRequestedFor(urlPathEqualTo("/api/campus/leave-brief"))
                .withHeader("X-User-Id", equalTo("1"))
                .withQueryParam("at", equalTo("2026-11-16T17:08:00+09:00"))
                .withQueryParam("mode", equalTo("LEAVE"))
                .withQueryParam("stop", equalTo("공대 앞"))
                .withoutQueryParam("evil"));
    }

    @Test
    @DisplayName("mcp-server의 400을 그대로")
    void relaysError() throws Exception {
        // given
        mcpServer.stubFor(get(urlPathEqualTo("/api/campus/leave-brief")).willReturn(okJson("{\"code\":\"INVALID_REQUEST\"}")
                .withStatus(400)));

        // when
        HttpResponse<String> response = send("?at=bad", Map.of("X-User-Id", "1"));

        // then
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }

    @Test
    @DisplayName("mcp-server 연결이 끊기면 503 TOOLS_UNAVAILABLE")
    void unavailable() throws Exception {
        // given
        mcpServer.stubFor(get(urlPathEqualTo("/api/campus/leave-brief"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        // when
        HttpResponse<String> response = send("", Map.of("X-User-Id", "1"));

        // then
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("TOOLS_UNAVAILABLE");
    }

    @Test
    @DisplayName("로그인 헤더가 없으면 401, mcp-server를 부르지 않는다")
    void unauthorized() throws Exception {
        // when
        HttpResponse<String> response = send("", Map.of());

        // then
        assertThat(response.statusCode()).isEqualTo(401);
        mcpServer.verify(0, anyRequestedFor(anyUrl()));
    }
}
