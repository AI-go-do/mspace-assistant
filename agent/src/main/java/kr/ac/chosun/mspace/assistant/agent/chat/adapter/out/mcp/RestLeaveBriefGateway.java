package kr.ac.chosun.mspace.assistant.agent.chat.adapter.out.mcp;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import kr.ac.chosun.mspace.assistant.agent.chat.application.AgentProperties;
import kr.ac.chosun.mspace.assistant.agent.chat.application.ConfirmationGateway.Relayed;
import kr.ac.chosun.mspace.assistant.agent.chat.application.LeaveBriefGateway;
import kr.ac.chosun.mspace.assistant.agent.chat.application.UserHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** mcp-server의 /api/campus/leave-brief를 학생 헤더로 부른다. at·mode·stop만 골라 인코딩해 넘긴다(다른 쿼리는 버린다) */
@Component
class RestLeaveBriefGateway implements LeaveBriefGateway {

    static final String UNAVAILABLE =
            "{\"code\":\"TOOLS_UNAVAILABLE\",\"message\":\"나갈 때 안내를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.\"}";

    private final RestClient mcpServer;

    RestLeaveBriefGateway(AgentProperties props) {
        // HTTP/1.1 고정: TS-04와 같은 이유 (h2c 업그레이드 끊김)
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(props.timeout()).build());
        factory.setReadTimeout(props.timeout());
        this.mcpServer = RestClient.builder().baseUrl(props.mcpServerUrl()).requestFactory(factory).build();
    }

    @Override
    public Relayed relay(UserHeaders user, String at, String mode, String stop) {
        try {
            return mcpServer.get()
                    .uri(b -> {
                        b.path("/api/campus/leave-brief");
                        // 값은 URI 변수로 넘겨야 +09:00의 +까지 %2B로 인코딩된다 (그대로 붙이면 받는 쪽에서 공백이 된다)
                        if (at != null && !at.isBlank()) {
                            b.queryParam("at", "{at}");
                        }
                        if (mode != null && !mode.isBlank()) {
                            b.queryParam("mode", "{mode}");
                        }
                        if (stop != null && !stop.isBlank()) {
                            b.queryParam("stop", "{stop}");
                        }
                        return b.build(java.util.Map.of("at", at == null ? "" : at, "mode", mode == null ? "" : mode,
                                "stop", stop == null ? "" : stop));
                    })
                    .headers(h -> user.values().forEach(h::set))
                    .exchange((req, res) -> new Relayed(res.getStatusCode().value(),
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (RestClientException e) { // 연결 실패·끊김·본문 읽기 실패 모두 503
            return new Relayed(503, UNAVAILABLE);
        }
    }
}
