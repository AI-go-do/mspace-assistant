package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 나갈 때 안내 (GET /api/campus/leave-brief). 모델을 거치지 않고 고정 문장에 값만 끼운다.
 * 값이 없는 항목은 null이고, message에서도 그 문장을 뺀다.
 *
 * @param mode    LEAVE(지금 나갈 때) · MORNING(첫 수업 기준 늦어도 탈 셔틀) · LAST_CLASS(마지막 수업 끝날 때)
 * @param at      기준 시각 (+09:00)
 * @param classAt MORNING은 첫 수업 시작, LAST_CLASS는 마지막 수업 끝 (HH:mm). LEAVE거나 그날 수업이 없으면 null
 * @param shuttle 셔틀 하나. 남은 차가 없거나 공휴일이면 null
 * @param busStop 시내버스를 본 정류장 이름 (예: "조선대해오름관"). cityBus가 null이면 null
 * @param cityBus 곧 오는 시내버스 (정류장 양쪽 방향을 합쳐 가까운 순). 기준 시각이 지금이 아니거나, 키가 없거나, 실패·시간 초과면 null. 오는 버스가 없으면 빈 목록
 * @param weather 강수와 비 올 확률. 날씨를 끈 경우·실패·시간 초과·오늘·내일 밖이면 null
 * @param message 화면에 그대로 보이고 [듣기]로 읽는 문장
 */
public record LeaveBrief(String mode, OffsetDateTime at, String classAt, NextShuttle shuttle, String busStop, List<Bus> cityBus,
                         Weather weather, String message) {

    /**
     * @param inMinutes 도착까지 남은 분 (광주 버스정보 값 그대로). 모르면 null
     * @param toward    그 방향의 다음 정류장 (어느 쪽에서 타는지)
     */
    public record Bus(String routeName, Integer inMinutes, String toward) {
    }

    /**
     * @param precip RAIN · SNOW · NONE. 기준 시각이 지금이면 그 시각 칸, 아니면 그날 낮 대표 날씨
     * @param pop    그날 가장 높은 비 올 확률(%). 모르면 null
     */
    public record Weather(String precip, Integer pop) {
    }

    public enum Mode { LEAVE, MORNING, LAST_CLASS }
}
