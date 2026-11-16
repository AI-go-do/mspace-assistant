package kr.ac.chosun.mspace.assistant.agent.chat.application;

import kr.ac.chosun.mspace.assistant.agent.chat.application.ConfirmationGateway.Relayed;

/**
 * 나갈 때 안내 화면이 셔틀·시내버스·날씨 한 줄 안내를 받는 길. mcp-server의 GET /api/campus/leave-brief를 학생 헤더로 그대로 부른다.
 * 모델은 거치지 않는다(문장은 mcp-server가 고정 틀에 값만 끼워 만든다).
 */
public interface LeaveBriefGateway {

    /**
     * @param at   ISO-8601 시각. null이면 지금
     * @param mode LEAVE · MORNING · LAST_CLASS. null이면 LEAVE
     * @param stop 시내버스 타는 곳(학생 말 그대로). null이면 기본 정류장
     * @return mcp-server가 준 상태 코드와 본문. 닿지 못하면 503 TOOLS_UNAVAILABLE
     */
    Relayed relay(UserHeaders user, String at, String mode, String stop);
}
