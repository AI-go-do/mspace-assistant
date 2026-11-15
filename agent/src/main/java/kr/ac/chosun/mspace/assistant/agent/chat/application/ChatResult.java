package kr.ac.chosun.mspace.assistant.agent.chat.application;

import java.util.List;

/**
 * 채팅 한 번의 결과 (화면용).
 *
 * @param reply         학생에게 보여 줄 답
 * @param confirmations 쓰기 도구가 만든 확인안. 화면은 이걸로 [확인] 카드를 그린다 (토큰은 모델에 보이지 않음)
 * @param accessCodeCards 입실 번호 카드. 화면이 GET /api/agent/reservations/{id}/access-code로 번호를 받아 그린다
 * @param toolCalls     이번에 부른 도구 수 (측정용)
 * @param stoppedByLimit 도구 호출 최대 횟수를 넘어 멈췄으면 true
 * @param tools         부른 도구 이름(부른 순서, 중복 포함). 측정(#9)이 "맞는 도구를 골랐는지" 보는 데 쓴다. 인자는 넣지 않는다
 * @param hints         화면에 줄 신호. {@link #HINT_OPEN_SCHEDULE}: 시간표가 없어서(NO_SCHEDULE) 답했으니 [내 시간표] 버튼을 보여 달라.
 *                      {@link #HINT_PICK_FRIENDS}: 함께할 사람을 물었으니 친구 버튼을 보여 달라
 * @param suggestions   답 아래 "다음 말" 버튼 글(최대 3개, 없으면 빈 목록). 누르면 그 글을 그대로 채팅으로 보낸다.
 *                      마지막 도구 결과로 규칙이 정한다({@link QuickReplies}). 확인 카드가 있으면 비어 있다
 */
public record ChatResult(String reply, List<Confirmation> confirmations, List<AccessCodeCard> accessCodeCards,
                         int toolCalls, boolean stoppedByLimit, List<String> tools, List<String> hints,
                         List<String> suggestions) {

    /** my_schedule이 NO_SCHEDULE을 돌려줬다. 화면은 답 아래에 [내 시간표 넣기] 버튼을 그린다 (설계 5장 다음 단계 ③) */
    public static final String HINT_OPEN_SCHEDULE = "OPEN_SCHEDULE";

    /**
     * 비서가 함께할 사람(인원)을 물었다 (FR-AGT-105). 화면은 친구 목록을 버튼으로 띄워 "누구랑?"을 고르게 하고,
     * 고른 수로 "나 포함 N명"만 보낸다(친구 이름·학번은 모델로 가지 않음). 고른 친구는 다음 확인 카드 칸에 미리 채운다
     */
    public static final String HINT_PICK_FRIENDS = "PICK_FRIENDS";

    /**
     * needsParticipants: 확인 카드에서 꼭 받을 학번 수(= minParticipants). 대표자 빼고.
     * min~maxParticipants: 받을 수 있는 학번 수. 인원을 말했으면 둘이 같고, 말하지 않았으면("아무렇게나") 방 최소−1 ~ 최대−1.
     * 화면은 max개 칸을 그리고 min개를 채우면 [확인]을 켠다
     */
    public record Confirmation(String tool, String token, String summary, List<String> notes, int needsParticipants,
                               String expiresAt, int minParticipants, int maxParticipants) {

        /** 학번 수가 정해진 카드 */
        public Confirmation(String tool, String token, String summary, List<String> notes, int needsParticipants,
                            String expiresAt) {
            this(tool, token, summary, notes, needsParticipants, expiresAt, needsParticipants, needsParticipants);
        }
    }

    /** 번호는 들어 있지 않다. 카드를 그릴 때 화면이 따로 받는다 (모델·대화 기록에 번호가 남지 않게) */
    public record AccessCodeCard(long reservationId) {
    }
}
