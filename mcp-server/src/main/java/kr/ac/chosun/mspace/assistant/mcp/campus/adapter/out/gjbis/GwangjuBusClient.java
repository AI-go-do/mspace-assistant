package kr.ac.chosun.mspace.assistant.mcp.campus.adapter.out.gjbis;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.BusArrivalPort;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.BusArrivals;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 광주 버스정보 공공 API (공공데이터포털 15157923, 무료). 학교 정류장 번호만 보내고 학생 정보는 보내지 않는다.
 * 실제 응답(11/15 dev에서 키로 확인)은 목록을 한 겹 더 싼다: 도착은 {@code ARRIVE_LIST.ITEM[]}, 정류소는 {@code STATION_LIST.ITEM[]}.
 * 예전 광주 BIS 모양({@code BUSSTOP_LIST[]}, ITEM 없음)도 같이 읽는다. 항목 필드(LINE_NAME·REMAIN_MIN·REMAIN_STOP, ARS_ID·BUSSTOP_ID)는
 * 예전 모양을 따랐다. 모양이 다르면 지어내지 않고 실패로 돌려준다.
 */
@Component
class GwangjuBusClient implements BusArrivalPort {

    private static final Logger log = LoggerFactory.getLogger(GwangjuBusClient.class);

    private static final String ARRIVE_LIST = "ARRIVE_LIST";
    private static final String ITEM = "ITEM";

    private final RestClient rest;
    private final JsonMapper json;
    private final CampusProperties.CityBus props;
    private final Clock clock;
    private volatile String busstopId;
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    GwangjuBusClient(CampusProperties props, JsonMapper json, Clock clock) {
        this.props = props.cityBus();
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(this.props.timeout()).build());
        factory.setReadTimeout(this.props.timeout());
        this.rest = RestClient.builder().baseUrl(this.props.baseUrl()).requestFactory(factory).build();
        this.json = json;
        this.clock = clock;
        this.busstopId = this.props.busstopId().isBlank() ? null : this.props.busstopId();
    }

    /** buses가 null이면 실패를 기억한 것이다: 실패도 cache 동안 다시 부르지 않아 API 장애 때 호출이 몰리지 않게 한다 */
    private record Cached(Instant at, List<BusArrivals.Bus> buses) {
        Optional<List<BusArrivals.Bus>> result() {
            return Optional.ofNullable(buses);
        }
    }

    @Override
    public Optional<List<BusArrivals.Bus>> arrivals() {
        if (!props.connected()) {
            return Optional.empty();
        }
        Cached c = cached.get();
        if (fresh(c, clock.instant())) {
            return c.result();
        }
        // 캐시가 끝난 순간 학생 여럿이 물어도 API는 한 번만 부른다: 한 요청만 갱신하고 나머지는 기다렸다 새 값을 쓴다
        synchronized (this) {
            c = cached.get();
            Instant now = clock.instant();
            if (fresh(c, now)) {
                return c.result();
            }
            return refresh(now);
        }
    }

    private boolean fresh(Cached c, Instant now) {
        return c != null && c.at().plus(props.cache()).isAfter(now);
    }

    private Optional<List<BusArrivals.Bus>> refresh(Instant now) {
        Optional<List<BusArrivals.Bus>> result = call();
        cached.set(new Cached(now, result.orElse(null)));
        return result;
    }

    private Optional<List<BusArrivals.Bus>> call() {
        long started = System.nanoTime();
        boolean ok = false;
        try {
            String id = busstopId();
            if (id == null) {
                return Optional.empty();
            }
            Optional<List<BusArrivals.Bus>> parsed = parseArrivals(get(props.arrivePath(), "BUSSTOP_ID", id));
            ok = parsed.isPresent();
            return parsed;
        } catch (RestClientException e) {
            log.warn("citybus 호출 실패 cause={}", e.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            log.info("citybus ok={} {}ms", ok, (System.nanoTime() - started) / 1_000_000);
        }
    }

    /** 표지판 번호(ARS)와 API의 정류소 ID는 다른 체계라, ID를 안 정했으면 정류소 정보에서 한 번 찾아 기억한다 */
    private String busstopId() {
        String id = busstopId;
        if (id != null) {
            return id;
        }
        id = findBusstopId(get(props.stationPath(), null, null), props.arsId());
        if (id == null) {
            log.warn("citybus 정류소 ID를 찾지 못함");
        }
        busstopId = id;
        return id;
    }

    private String get(String path, String param, String value) {
        return rest.get().uri(b -> {
            // 키를 URI 변수로 넘겨야 +·/·=가 엄격히 인코딩된다 (그대로 붙이면 +가 공백으로 읽혀 인증 실패)
            b.path(path).queryParam("serviceKey", "{serviceKey}").queryParam("resultType", "json");
            if (param != null) {
                b.queryParam(param, value);
            }
            return b.build(props.serviceKey());
        }).retrieve().body(String.class);
    }

    String findBusstopId(String body, String arsId) {
        try {
            for (JsonNode s : list(body, "STATION_LIST")) {
                if (arsId.equals(text(s, "ARS_ID"))) {
                    return text(s, "BUSSTOP_ID");
                }
            }
        } catch (JacksonException e) {
            log.warn("citybus 정류소 응답 해석 실패 cause={}", e.getClass().getSimpleName());
        }
        return null;
    }

    Optional<List<BusArrivals.Bus>> parseArrivals(String body) {
        try {
            JsonNode root = body == null ? null : json.readTree(body);
            if (root == null) {
                return Optional.empty();
            }
            JsonNode rows = root.findValue("ROW_COUNT") != null ? root.findValue("ROW_COUNT") : root.findValue("ROWCOUNT");
            int rowCount = rows == null ? -1 : rows.asInt(-1);
            String name = root.findValue(ARRIVE_LIST) != null ? ARRIVE_LIST : "BUSSTOP_LIST";
            List<JsonNode> items = list(body, name);
            // 모양을 모르는 응답(오류 XML 등)이나 "N건"이라면서 목록이 없는 응답은 "오는 버스 없음"으로 바꾸지 않는다.
            // 목록 칸이 있고 ITEM이 빈 배열이면(건수 칸이 없어도) 정상 0건이다
            if (items.isEmpty() && rowCount != 0 && !emptyItems(root.findValue(name))) {
                return Optional.empty();
            }
            List<BusArrivals.Bus> buses = new ArrayList<>();
            for (JsonNode b : items) {
                String line = text(b, "LINE_NAME");
                if (line == null) {
                    return Optional.empty(); // 항목을 읽지 못하면 일부만 보여 주지 않는다
                }
                buses.add(new BusArrivals.Bus(line, number(b, "REMAIN_MIN"), number(b, "REMAIN_STOP")));
            }
            buses.sort(Comparator.comparing(BusArrivals.Bus::minutes, Comparator.nullsLast(Comparator.naturalOrder())));
            return Optional.of(List.copyOf(buses));
        } catch (JacksonException e) {
            log.warn("citybus 도착 응답 해석 실패 cause={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** 이름이 같은 목록을 어디에 있든 찾는다. {@code {"ITEM":[...]}}처럼 한 겹 더 싸여 있으면 ITEM을 푼다. 하나뿐이면 객체도 받는다 */
    private List<JsonNode> list(String body, String name) {
        if (body == null) {
            return List.of();
        }
        JsonNode node = json.readTree(body).findValue(name);
        if (node != null && node.isObject() && node.has(ITEM)) {
            node = node.get(ITEM);
        }
        if (node == null || node.isNull()) {
            return List.of();
        }
        List<JsonNode> out = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(out::add);
        } else if (node.isObject()) {
            out.add(node);
        }
        return out;
    }

    /** {@code {"ITEM":[]}}처럼 목록 칸이 분명히 비어 있는가 */
    private static boolean emptyItems(JsonNode listNode) {
        if (listNode == null) {
            return false;
        }
        JsonNode items = listNode.isObject() ? listNode.get(ITEM) : listNode;
        return items != null && items.isArray() && items.isEmpty();
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isString() || v.isNumber() ? v.asString() : null;
    }

    private static Integer number(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isNumber()) {
            return v.asInt();
        }
        if (v.isString()) {
            try {
                return Integer.valueOf(v.asString().strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
