package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * city_bus_arrival 도구 결과.
 *
 * @param stop       고른 정류장 이름. 못 골랐으면 null
 * @param code       키가 없으면 NOT_CONNECTED, 타는 곳을 모르면 STOP_REQUIRED, 목록에 없는 곳이면 UNKNOWN_STOP,
 *                   모든 방향의 API가 실패하면 BUS_UNAVAILABLE, 정상이면 null
 * @param directions 방향별 곧 오는 버스. 정상인데 모두 비면 지금 오는 버스가 없다
 * @param choices    볼 수 있는 정류장 이름 (학생 말을 고를 때만 쓰고, 묻기 전에 늘어놓지 않는다)
 * @param measuredAt 조회한 시각
 * @param note       학생에게 그대로 전할 문장. 없으면 null
 */
public record BusArrivals(String stop, String code, List<Direction> directions, List<String> choices,
                          OffsetDateTime measuredAt, String note) {

    /**
     * @param toward 이 방향의 다음 정류장
     * @param arsId  정류장 표지판 번호
     * @param code   이 방향만 API가 실패하면 BUS_UNAVAILABLE, 정상이면 null
     * @param buses  곧 오는 버스 (가까운 순)
     */
    public record Direction(String toward, String arsId, String code, List<Bus> buses) {
    }

    /**
     * @param line    노선 번호 (예: "급행03")
     * @param minutes 도착까지 남은 분 (API 값 그대로)
     * @param stops   남은 정류장 수. 모르면 null
     */
    public record Bus(String line, Integer minutes, Integer stops) {
    }
}
