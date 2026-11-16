package kr.ac.chosun.mspace.assistant.mcp.campus;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import kr.ac.chosun.mspace.assistant.mcp.McpToolTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** GET /api/campus/leave-brief: 화면용 REST. 시내버스·날씨 가짜 서버는 응답을 안 정해 두어 둘 다 실패 → null */
class LeaveBriefApiTest extends McpToolTestSupport {

    HttpResponse<String> get(String query, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/campus/leave-brief" + query));
        headers.forEach(request::header);
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    @DisplayName("로그인 헤더가 없으면 401")
    void unauthorized() throws Exception {
        assertThat(get("", Map.of()).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("주소에 +09:00을 그대로 넣어 +가 공백이 되어도 시각으로 읽고, 외부 실패는 null로 둔 채 200")
    void plusAsSpace() throws Exception {
        // when: 내일 같은 미래 시각이라 시내버스는 부르지 않는다
        HttpResponse<String> res = get("?at=2026-11-16T12:05:00+09:00&mode=leave", Map.of("X-User-Id", "student-api"));

        // then
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        assertThat(res.body()).contains("\"mode\":\"LEAVE\"", "\"at\":\"2026-11-16T12:05:00+09:00\"", "\"cityBus\":null",
                "\"weather\":null", "\"message\":\"교내 순환 셔틀은 5분 뒤(12:10)에 와요.\"");
    }

    @Test
    @DisplayName("시각·mode 형식이 틀리면 400 INVALID_REQUEST")
    void invalid() throws Exception {
        assertThat(get("?at=tomorrow", Map.of("X-User-Id", "s")).body()).contains("INVALID_REQUEST");
        assertThat(get("?mode=NIGHT", Map.of("X-User-Id", "s")).statusCode()).isEqualTo(400);
    }
}
