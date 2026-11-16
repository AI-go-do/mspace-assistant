package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import kr.ac.chosun.mspace.assistant.mcp.common.SeoulTime;
import org.springframework.stereotype.Service;

/**
 * 학교 근처 시내버스 도착. 학생이 말한 타는 곳을 설정의 정류장 목록에서 골라 방향별로 보여 준다 (재웅 11/16).
 * 키가 없으면 지어내지 않고 "아직 연결 전", API가 실패하면 BUS_UNAVAILABLE로 답한다.
 * 학생 말은 정류장을 고르는 데만 쓰고 API에는 설정에 적힌 정류소 ID만 보낸다.
 */
@Service
public class CityBus {

    static final String NOT_CONNECTED_NOTE = "시내버스 도착 정보는 아직 연결 전이에요. 광주 버스 앱에서 타는 정류장을 찾아 주세요.";
    static final String ASK_NOTE = "어디서 타세요?";
    static final String UNKNOWN_NOTE = "그 정류장은 아직 볼 수 없어요. 지금은 %s만 볼 수 있어요.";
    static final String UNAVAILABLE_NOTE = "지금 시내버스 도착 정보를 받지 못했어요. 광주 버스 앱에서 %s(정류장 번호 %s)를 찾아 주세요.";
    static final String NONE_NOTE = "지금 이 정류장으로 오고 있는 버스가 없어요.";
    static final String PARTIAL_NONE_NOTE = "확인한 방향에는 지금 오고 있는 버스가 없고, 다른 방향은 지금 확인하지 못했어요.";
    static final String BASIS = "광주 버스정보 기준이에요. 도로 사정에 따라 몇 분 달라질 수 있어요.";
    static final String UNAVAILABLE = "BUS_UNAVAILABLE";

    private final CampusProperties.CityBus props;
    private final BusArrivalPort port;
    private final Clock clock;

    public CityBus(CampusProperties props, BusArrivalPort port, Clock clock) {
        this.props = props.cityBus();
        this.port = port;
        this.clock = clock;
    }

    /** @param said 학생이 말한 타는 곳 (예: "공대 앞"). 비면 STOP_REQUIRED로 되묻게 한다 */
    public BusArrivals now(String said) {
        OffsetDateTime at = OffsetDateTime.now(clock.withZone(SeoulTime.ZONE)).withNano(0);
        List<String> choices = props.stopNames();
        if (!props.connected()) {
            return new BusArrivals(null, "NOT_CONNECTED", List.of(), choices, at, NOT_CONNECTED_NOTE);
        }
        if (said == null || said.isBlank()) {
            return new BusArrivals(null, "STOP_REQUIRED", List.of(), choices, at, ASK_NOTE);
        }
        Optional<CampusProperties.Stop> found = props.find(said);
        if (found.isEmpty()) {
            return new BusArrivals(null, "UNKNOWN_STOP", List.of(), choices, at,
                    UNKNOWN_NOTE.formatted(String.join("·", choices)));
        }
        CampusProperties.Stop stop = found.get();
        List<BusArrivals.Direction> directions = stop.sides().stream()
                .map(side -> port.arrivals(side.busstopId())
                        .map(buses -> new BusArrivals.Direction(side.toward(), side.arsId(), null, buses))
                        .orElseGet(() -> new BusArrivals.Direction(side.toward(), side.arsId(), UNAVAILABLE, List.of())))
                .toList();
        if (directions.stream().allMatch(d -> UNAVAILABLE.equals(d.code()))) {
            String ars = stop.sides().stream().map(CampusProperties.Side::arsId).collect(Collectors.joining("·"));
            return new BusArrivals(stop.name(), UNAVAILABLE, directions, choices, at,
                    UNAVAILABLE_NOTE.formatted(stop.name(), ars));
        }
        // 실패한 방향도 buses는 비어 있으니, "오는 버스 없음"은 확인한 방향만 보고 말한다
        boolean none = directions.stream().allMatch(d -> d.buses().isEmpty());
        boolean partial = directions.stream().anyMatch(d -> UNAVAILABLE.equals(d.code()));
        String note = !none ? BASIS : partial ? PARTIAL_NONE_NOTE : NONE_NOTE;
        return new BusArrivals(stop.name(), null, directions, choices, at, note);
    }
}
