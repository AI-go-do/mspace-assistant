package kr.ac.chosun.mspace.assistant.mcp.campus.adapter.out.kma;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.Forecast;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.WeatherPort;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.WeatherProviderCondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기상청 단기예보 (공공데이터포털 "기상청_단기예보 조회서비스" getVilageFcst, 무료). 학교 격자(nx, ny)만 보내고 학생 정보는 보내지 않는다.
 * 학교 서버에서 Open-Meteo가 막혀(11/15) 같은 data.go.kr 키로 바꿨다. 키는 계정 단위라 버스 키와 같지만 이 서비스도 활용신청해야 한다.
 *
 * <p>오늘 최저·최고(TMN·TMX)가 들어 있는 그날 02시 발표(02시 전이면 전날 23시 발표)를 한 번 받아 오늘·내일을 만든다.
 * 그래서 "지금 기온"은 관측값이 아니라 지금 시각의 예보값이다. 같은 날 안에서는 설정한 시간(기본 10분) 동안 다시 부르지 않는다.
 */
@Component
@Conditional(WeatherProviderCondition.Kma.class)
class KmaWeatherClient implements WeatherPort {

    private static final Logger log = LoggerFactory.getLogger(KmaWeatherClient.class);

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    /** 02시 발표가 API에 올라오는 시각 (발표 후 약 10분, 여유를 둠) */
    private static final LocalTime FIRST_READY = LocalTime.of(2, 15);
    /** 낮 날씨를 대표할 시간대 (등하교·수업 시간) */
    private static final int DAY_FROM = 6;
    private static final int DAY_TO = 21;

    private final RestClient rest;
    private final JsonMapper json;
    private final CampusProperties.Weather props;
    private final Clock clock;
    private final int nx;
    private final int ny;
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    KmaWeatherClient(CampusProperties props, JsonMapper json, Clock clock) {
        this.props = props.weather();
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(this.props.timeout()).build());
        factory.setReadTimeout(this.props.timeout());
        this.rest = RestClient.builder().baseUrl(this.props.kmaBaseUrl()).requestFactory(factory).build();
        this.json = json;
        this.clock = clock;
        int[] grid = grid(this.props.latitude(), this.props.longitude());
        this.nx = grid[0];
        this.ny = grid[1];
    }

    private record Cached(Instant at, Forecast forecast) {
    }

    @Override
    public Optional<Forecast> forecast() {
        Cached c = cached.get();
        Instant now = clock.instant();
        if (c != null && c.at().plus(props.cache()).isAfter(now) && seoulDate(c.at()).equals(seoulDate(now))) {
            return Optional.of(c.forecast());
        }
        long started = System.nanoTime();
        boolean ok = false;
        try {
            LocalDateTime nowSeoul = LocalDateTime.ofInstant(now, SEOUL);
            LocalDate baseDate = nowSeoul.toLocalTime().isBefore(FIRST_READY) ? nowSeoul.toLocalDate().minusDays(1) : nowSeoul.toLocalDate();
            String baseTime = nowSeoul.toLocalTime().isBefore(FIRST_READY) ? "2300" : "0200";
            String body = rest.get().uri(b -> b.path("/getVilageFcst")
                            // 키를 URI 변수로 넘겨야 +·/·=가 엄격히 인코딩된다 (그대로 붙이면 +가 공백으로 읽혀 인증 실패)
                            .queryParam("serviceKey", "{serviceKey}")
                            .queryParam("pageNo", 1)
                            .queryParam("numOfRows", 1000)
                            .queryParam("dataType", "JSON")
                            .queryParam("base_date", baseDate.format(DATE))
                            .queryParam("base_time", baseTime)
                            .queryParam("nx", nx)
                            .queryParam("ny", ny)
                            .build(props.serviceKey()))
                    .retrieve().body(String.class);
            Optional<Forecast> parsed = parse(body, nowSeoul);
            parsed.ifPresent(f -> cached.set(new Cached(now, f)));
            ok = parsed.isPresent();
            return parsed;
        } catch (RestClientException e) {
            log.warn("weather 호출 실패 cause={}", e.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            log.info("weather(kma) ok={} {}ms", ok, (System.nanoTime() - started) / 1_000_000);
        }
    }

    /** 시각별 예보 칸 (카테고리 → 값 문자열) */
    private record Hour(Map<String, String> values) {
        Double number(String category) {
            String v = values.get(category);
            if (v == null) {
                return null;
            }
            try {
                return Double.valueOf(v.strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    Optional<Forecast> parse(String body, LocalDateTime nowSeoul) {
        if (body == null) {
            return Optional.empty();
        }
        try {
            JsonNode response = json.readTree(body).path("response");
            // 키 미등록·한도 초과 등은 resultCode가 00이 아니다 (또는 JSON이 아닌 XML 오류 → 해석 실패)
            if (!"00".equals(response.path("header").path("resultCode").asString(""))) {
                log.warn("weather(kma) 오류 응답 code={}", response.path("header").path("resultCode").asString("?"));
                return Optional.empty();
            }
            JsonNode items = response.path("body").path("items").path("item");
            if (!items.isArray() || items.isEmpty()) {
                return Optional.empty();
            }
            Map<LocalDate, TreeMap<Integer, Hour>> byDay = new TreeMap<>();
            for (JsonNode it : items) {
                LocalDate d = LocalDate.parse(it.path("fcstDate").asString(""), DATE);
                int hour = Integer.parseInt(it.path("fcstTime").asString("").substring(0, 2));
                byDay.computeIfAbsent(d, k -> new TreeMap<>())
                        .computeIfAbsent(hour, k -> new Hour(new HashMap<>()))
                        .values().put(it.path("category").asString(""), it.path("fcstValue").asString(""));
            }
            LocalDate today = nowSeoul.toLocalDate();
            List<Forecast.Day> days = new ArrayList<>();
            for (LocalDate d : List.of(today, today.plusDays(1))) {
                TreeMap<Integer, Hour> hours = byDay.get(d);
                if (hours != null) {
                    days.add(day(d, hours));
                }
            }
            if (days.isEmpty()) {
                return Optional.empty();
            }
            // 기온은 가까운 칸으로 채워도 되지만, 날씨 코드는 지금 시각 칸이 있을 때만 (02시 발표는 03시부터라
            // 02시대에 03시 비를 "지금 비"로 말하지 않게)
            TreeMap<Integer, Hour> todayHours = byDay.get(today);
            Hour near = nowHour(todayHours, nowSeoul.getHour());
            Hour exact = todayHours == null ? null : todayHours.get(nowSeoul.getHour());
            return Optional.of(new Forecast(near == null ? null : near.number("TMP"), exact == null ? null : code(exact),
                    List.copyOf(days)));
        } catch (JacksonException | DateTimeParseException | NumberFormatException | IndexOutOfBoundsException e) {
            log.warn("weather(kma) 응답 해석 실패 cause={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static Forecast.Day day(LocalDate date, TreeMap<Integer, Hour> hours) {
        Double min = null;
        Double max = null;
        Integer pop = null;
        for (Hour h : hours.values()) {
            min = pick(min, h.number("TMN"), true);
            max = pick(max, h.number("TMX"), false);
            Double p = h.number("POP");
            if (p != null && (pop == null || p > pop)) {
                pop = p.intValue();
            }
        }
        // TMN·TMX가 없는 날(이미 지난 시각 등)은 시각별 기온에서 고른다
        if (min == null || max == null) {
            Double lo = null;
            Double hi = null;
            for (Hour h : hours.values()) {
                lo = pick(lo, h.number("TMP"), true);
                hi = pick(hi, h.number("TMP"), false);
            }
            min = min == null ? lo : min;
            max = max == null ? hi : max;
        }
        return new Forecast.Day(date, dayCode(hours), min, max, pop);
    }

    private static Double pick(Double cur, Double v, boolean lower) {
        if (v == null) {
            return cur;
        }
        if (cur == null) {
            return v;
        }
        return lower ? Math.min(cur, v) : Math.max(cur, v);
    }

    /** 낮 시간대에 눈 → 눈, 비 → 비, 아니면 가장 많이 나온 하늘 상태. 낮 칸이 없으면 있는 칸 전부로 본다 */
    static Integer dayCode(TreeMap<Integer, Hour> hours) {
        var daytime = hours.subMap(DAY_FROM, true, DAY_TO, true);
        var use = daytime.isEmpty() ? hours : daytime;
        boolean rain = false;
        Map<Integer, Integer> sky = new HashMap<>();
        for (Hour h : use.values()) {
            Integer c = code(h);
            if (c == null) {
                continue;
            }
            if (c == SNOW) {
                return SNOW;
            }
            rain |= c == RAIN || c == SHOWER;
            if (c == CLEAR || c == CLOUDY) {
                sky.merge(c, 1, Integer::sum);
            }
        }
        if (rain) {
            return RAIN;
        }
        return sky.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private static final int CLEAR = 0;
    private static final int CLOUDY = 3;
    private static final int RAIN = 61;
    private static final int SNOW = 71;
    private static final int SHOWER = 80;

    /**
     * 기상청 코드 → WMO 코드 (WeatherCode가 한국어로 바꾼다).
     * 강수형태 PTY: 0 없음 · 1 비 · 2 비/눈 · 3 눈 · 4 소나기. 하늘상태 SKY: 1 맑음 · 3 구름많음 · 4 흐림.
     * 구름많음은 WMO에 딱 맞는 칸이 없어 흐림(3)으로 둔다.
     */
    static Integer code(Hour h) {
        Double pty = h.number("PTY");
        if (pty != null && pty.intValue() != 0) {
            return switch (pty.intValue()) {
                case 3 -> SNOW;
                case 4 -> SHOWER;
                default -> RAIN;
            };
        }
        Double sky = h.number("SKY");
        if (sky == null) {
            return null;
        }
        return sky.intValue() == 1 ? CLEAR : CLOUDY;
    }

    /** 지금 시각의 칸, 없으면 그 뒤 가장 가까운 칸 (02시 발표는 03시부터 있다) */
    private static Hour nowHour(TreeMap<Integer, Hour> today, int hour) {
        if (today == null) {
            return null;
        }
        var e = today.ceilingEntry(hour);
        if (e == null) {
            e = today.floorEntry(hour);
        }
        return e == null ? null : e.getValue();
    }

    private static LocalDate seoulDate(Instant t) {
        return t.atZone(SEOUL).toLocalDate();
    }

    /**
     * 위경도 → 기상청 격자 (기상청 동네예보 격자 변환, 람베르트 정각원추도법. 격자 5km, 기준 북위 38·동경 126, 원점 (43, 136)).
     * 조선대(35.1408, 126.9300)는 (60, 74)가 나온다.
     */
    static int[] grid(double lat, double lon) {
        double re = 6371.00877 / 5.0;
        double degrad = Math.PI / 180.0;
        double slat1 = 30.0 * degrad;
        double slat2 = 60.0 * degrad;
        double olon = 126.0 * degrad;
        double olat = 38.0 * degrad;
        double sn = Math.log(Math.cos(slat1) / Math.cos(slat2))
                / Math.log(Math.tan(Math.PI * 0.25 + slat2 * 0.5) / Math.tan(Math.PI * 0.25 + slat1 * 0.5));
        double sf = Math.pow(Math.tan(Math.PI * 0.25 + slat1 * 0.5), sn) * Math.cos(slat1) / sn;
        double ro = re * sf / Math.pow(Math.tan(Math.PI * 0.25 + olat * 0.5), sn);
        double ra = re * sf / Math.pow(Math.tan(Math.PI * 0.25 + lat * degrad * 0.5), sn);
        double theta = lon * degrad - olon;
        if (theta > Math.PI) {
            theta -= 2.0 * Math.PI;
        }
        if (theta < -Math.PI) {
            theta += 2.0 * Math.PI;
        }
        theta *= sn;
        int x = (int) Math.floor(ra * Math.sin(theta) + 43 + 0.5);
        int y = (int) Math.floor(ro - ra * Math.cos(theta) + 136 + 0.5);
        return new int[] {x, y};
    }
}
