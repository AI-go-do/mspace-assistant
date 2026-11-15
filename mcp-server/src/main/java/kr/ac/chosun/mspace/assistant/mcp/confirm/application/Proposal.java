package kr.ac.chosun.mspace.assistant.mcp.confirm.application;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 쓰기 도구 1단계 결과. 모델은 summary를 학생에게 보여 주고, 화면은 confirmToken으로 [확인] 버튼을 만든다.
 * 실행은 학생이 버튼을 눌렀을 때 확인 API(POST /api/confirmations/{token})로만 일어난다. 모델은 그 API를 부를 수 없다.
 *
 * @param needsParticipants 확인 카드에서 꼭 받아야 할 참여자 학번 수 (예약 생성만, 나머지는 0). minParticipants와 같다
 * @param minParticipants   받을 학번 최소 수(대표자 빼고). 이만큼 채워야 [확인]을 누를 수 있다
 * @param maxParticipants   받을 학번 최대 수(대표자 빼고). 인원을 말했으면 min과 같고, 말하지 않았으면 방 최대 인원 − 1
 */
public record Proposal(String confirmToken, OffsetDateTime expiresAt, String summary, List<String> notes,
                       int needsParticipants, int minParticipants, int maxParticipants) {

    /** 참여자 수가 정해진 확인안(취소·퇴실·연장은 0) */
    public Proposal(String confirmToken, OffsetDateTime expiresAt, String summary, List<String> notes, int participants) {
        this(confirmToken, expiresAt, summary, notes, participants, participants, participants);
    }
}
