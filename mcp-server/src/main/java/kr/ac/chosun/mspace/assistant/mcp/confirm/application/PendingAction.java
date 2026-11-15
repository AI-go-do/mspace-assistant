package kr.ac.chosun.mspace.assistant.mcp.confirm.application;

import java.time.OffsetDateTime;

/** 학생 확인을 기다리는 쓰기 작업. 모델이 고른 내용 그대로이고, 학번은 들어 있지 않다 (A-5) */
public sealed interface PendingAction {

    /**
     * 예약 만들기. 참여자 학번은 확인 카드에서 따로 받는다. 받을 수는 minOthers~maxOthers명(대표자 빼고).
     * 인원을 말했으면 둘 다 headcount − 1, 말하지 않았으면("아무렇게나") 방의 최소−1 ~ 최대−1
     */
    record Create(int roomId, OffsetDateTime startAt, OffsetDateTime endAt, int minOthers, int maxOthers)
            implements PendingAction {
    }

    /** 지금 바로 쓰기 (FR-RSV-103). 시작은 core가 [확인]을 누른 시각으로 정한다. 참여자 학번 수는 Create와 같은 규칙 */
    record StartNow(int roomId, OffsetDateTime endAt, int minOthers, int maxOthers) implements PendingAction {
    }

    record Cancel(long reservationId) implements PendingAction {
    }

    record Checkout(long reservationId) implements PendingAction {
    }

    /** 연장하기 (FR-RSV-105). 지금 예약을 퇴실하고 지금부터 newEndAt까지 새 예약을 IN_USE로 만든다 */
    record Continue(long reservationId, OffsetDateTime newEndAt) implements PendingAction {
    }
}
