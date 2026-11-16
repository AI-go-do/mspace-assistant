package kr.ac.chosun.mspace.assistant.mcp.campus.adapter.in.web;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBrief;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBriefService;
import kr.ac.chosun.mspace.assistant.mcp.common.CoreApiException;
import kr.ac.chosun.mspace.assistant.mcp.common.adapter.in.web.ForwardedCredentials;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 나갈 때 안내 API. MCP 도구가 아니라 화면용 REST라서 모델 도구 목록은 그대로다(평가 점수에 영향 없음).
 * 학생 화면이 agent(GET /api/agent/leave-brief)를 거쳐 학생 본인 헤더로 부른다.
 * <ul>
 *   <li>GET /api/campus/leave-brief?at=2026-11-16T17:08:00+09:00&amp;mode=LEAVE → 200 {@link LeaveBrief}</li>
 *   <li>mode: LEAVE(기본) · MORNING · LAST_CLASS. at이 없으면 지금</li>
 *   <li>stop: 시내버스 타는 곳(학생 말, 예: "공대 앞"). 없으면 설정 목록의 첫 정류장. 목록 밖이면 cityBus null</li>
 * </ul>
 */
@RestController
class LeaveBriefController {

    private final LeaveBriefService service;
    private final ForwardedCredentials credentials;

    LeaveBriefController(LeaveBriefService service, ForwardedCredentials credentials) {
        this.service = service;
        this.credentials = credentials;
    }

    @GetMapping("/api/campus/leave-brief")
    ResponseEntity<LeaveBrief> brief(@RequestHeader HttpHeaders headers,
                                     @RequestParam(required = false) String at,
                                     @RequestParam(required = false) String mode,
                                     @RequestParam(required = false) String stop) {
        LeaveBrief brief = service.brief(credentials.require(headers), parseAt(at), parseMode(mode), stop);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(brief);
    }

    /** 주소창에서 +09:00의 +가 공백으로 바뀌어 오는 경우를 되돌린다 (?at=…T17:08:00+09:00을 인코딩 없이 보낸 경우) */
    static OffsetDateTime parseAt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.strip().replace(' ', '+'));
        } catch (DateTimeParseException e) {
            throw new CoreApiException("INVALID_REQUEST", "at은 2026-11-16T17:08:00+09:00 같은 ISO-8601 시각이어야 해요.");
        }
    }

    static LeaveBrief.Mode parseMode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LeaveBrief.Mode.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new CoreApiException("INVALID_REQUEST", "mode는 LEAVE, MORNING, LAST_CLASS 중 하나여야 해요.");
        }
    }
}
