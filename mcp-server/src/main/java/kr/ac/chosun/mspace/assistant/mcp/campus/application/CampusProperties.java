package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.net.URI;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 학교 생활 도구 설정 (application.yml의 mspace.campus). 11차 회의(11/13) 재웅 제안: 아침 브리핑에 날씨·교내 셔틀.
 *
 * @param weather 날씨 예보 (기상청 단기예보 또는 Open-Meteo)
 * @param shuttle 교내 셔틀 시간표 (정해진 시각. 실시간 위치 아님)
 * @param cityBus 학교 근처 시내버스 정류장 도착 정보 (광주 버스정보 공공 API, 키 필요)
 */
@ConfigurationProperties("mspace.campus")
public record CampusProperties(Weather weather, Shuttle shuttle, CityBus cityBus) {

    public CampusProperties {
        weather = weather == null ? new Weather(true, null, null, null, null, 0, 0, null, null, 0, null) : weather;
        shuttle = shuttle == null ? new Shuttle(null, null, List.of(), List.of()) : shuttle;
        cityBus = cityBus == null ? new CityBus(null, null, null, null, null, null) : cityBus;
    }

    /**
     * @param enabled         false면 도구가 "지금은 날씨를 볼 수 없어요"로 답한다
     * @param provider        kma(기상청 단기예보) · open-meteo · auto(키가 있으면 kma). 학교 서버는 open-meteo가 막혀 kma를 쓴다(11/15)
     * @param serviceKey      공공데이터포털 일반 인증키(Decoding). 버스 키와 같은 값, 단 "기상청_단기예보 조회서비스" 활용신청이 따로 필요
     * @param kmaBaseUrl      기상청 단기예보 주소. 테스트에서 가짜 서버로 바꾼다
     * @param baseUrl         Open-Meteo 주소. 테스트에서 가짜 서버로 바꾼다
     * @param latitude        위도 (조선대, 확인 필요)
     * @param longitude       경도
     * @param place           답에 쓰는 지역 이름
     * @param timeout         예보 서버 연결·읽기 제한
     * @param umbrellaPercent 비 올 확률이 이 값 이상이면 우산 챙기라고 한다
     * @param cache           같은 예보를 다시 쓰는 시간 (예보 서버 호출을 줄인다). 테스트는 0
     */
    public record Weather(boolean enabled, String provider, String serviceKey, String kmaBaseUrl, String baseUrl,
                          double latitude, double longitude, String place, Duration timeout, int umbrellaPercent,
                          Duration cache) {

        public static final String KMA = "kma";
        public static final String OPEN_METEO = "open-meteo";

        public Weather {
            provider = provider == null || provider.isBlank() ? "auto" : provider.strip().toLowerCase();
            serviceKey = serviceKey == null ? "" : serviceKey.strip();
            kmaBaseUrl = kmaBaseUrl == null || kmaBaseUrl.isBlank()
                    ? "https://apis.data.go.kr/1360000/VilageFcstInfoService_2.0" : kmaBaseUrl.strip();
            baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.open-meteo.com" : baseUrl.strip();
            latitude = latitude == 0 ? 35.1408 : latitude;
            longitude = longitude == 0 ? 126.9300 : longitude;
            place = place == null || place.isBlank() ? "광주 조선대" : place;
            timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
            umbrellaPercent = umbrellaPercent <= 0 ? 50 : umbrellaPercent;
            cache = cache == null ? Duration.ofMinutes(10) : cache;
            // 키는 주소 뒤에 붙어 가므로 평문 HTTP로 보내지 않는다 (버스와 같은 규칙, 테스트용 로컬 가짜 서버만 예외)
            if (!serviceKey.isEmpty() && !CityBus.safe(kmaBaseUrl)) {
                throw new IllegalArgumentException("기상청 인증키가 있으면 주소는 https여야 해요");
            }
        }

        /** 실제로 쓸 예보 서버. auto면 키가 있을 때 기상청, 없으면 Open-Meteo */
        public String resolvedProvider() {
            return resolve(provider, serviceKey);
        }

        /** 설정 문자열만으로 고른다 (빈을 고르는 조건에서도 같은 규칙을 쓴다) */
        public static String resolve(String provider, String serviceKey) {
            String p = provider == null || provider.isBlank() ? "auto" : provider.strip().toLowerCase();
            if (p.equals(KMA) || p.equals(OPEN_METEO)) {
                return p;
            }
            return serviceKey == null || serviceKey.isBlank() ? OPEN_METEO : KMA;
        }
    }

    /**
     * 시내버스 도착 정보. 공공데이터포털 "전남광주통합특별시_광주버스정보"(https://www.data.go.kr/data/15157923/openapi.do).
     * 서비스 키가 비면 도구가 "아직 연결 전"으로 답한다 (키는 .env의 GWANGJU_BUS_KEY에만, 커밋하지 않는다).
     * 해오름관(1177)은 캠퍼스 안이라 시내버스가 거의 안 와서(11/16 dev 0건) 학교 근처 정류장 몇 곳을 목록으로 두고
     * 학생이 말한 타는 곳으로 고른다 (재웅 11/16, 시연용. 아무 정류장 찾기는 발표 뒤 #135).
     *
     * @param serviceKey 공공데이터포털에서 받은 일반 인증키(Decoding 값)
     * @param baseUrl    API 주소. 테스트에서 가짜 서버로 바꾼다
     * @param arrivePath 도착 정보 경로
     * @param stops      학생이 고를 수 있는 정류장. 비면 "아직 연결 전"
     * @param timeout    연결·읽기 제한
     * @param cache      같은 도착 정보를 다시 쓰는 시간 (정류소 방향마다. 학생이 많아도 API 호출을 줄인다)
     */
    public record CityBus(String serviceKey, String baseUrl, String arrivePath, List<Stop> stops, Duration timeout,
                          Duration cache) {

        public CityBus {
            serviceKey = orDefault(serviceKey, "");
            baseUrl = orDefault(baseUrl, "https://apis.data.go.kr/6290000/gj_bis");
            arrivePath = orDefault(arrivePath, "/arriveInfo");
            stops = stops == null ? List.of() : List.copyOf(stops);
            timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
            cache = cache == null ? Duration.ofSeconds(30) : cache;
            // 키는 주소 뒤에 붙어 가므로 평문 HTTP로 보내지 않는다 (테스트용 로컬 가짜 서버만 예외)
            if (!serviceKey.isBlank() && !safe(baseUrl)) {
                throw new IllegalArgumentException("시내버스 API 키가 있으면 주소는 https여야 해요");
            }
        }

        /** 비었으면 기본값, 아니면 앞뒤 공백을 뗀 값 */
        private static String orDefault(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value.strip();
        }

        /** https면 통과, http는 호스트가 정확히 localhost·127.0.0.1일 때만 (localhost.example.com 같은 우회 막음) */
        private static boolean safe(String url) {
            URI uri;
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException e) {
                return false;
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            String host = uri.getHost();
            return host != null && (scheme.equals("https")
                    || scheme.equals("http") && (host.equals("localhost") || host.equals("127.0.0.1")));
        }

        public boolean connected() {
            return !serviceKey.isBlank() && !stops.isEmpty();
        }

        public List<String> stopNames() {
            return stops.stream().map(Stop::name).toList();
        }

        /**
         * 학생 말("공대 앞", "정문", "해오름")에서 정류장을 고른다. 이름·별칭이 말 안에 들어 있으면 맞고, 여럿이면 말에서 더 뒤에 끝나는 것
         * (한국어는 "조선대학교 공과대학 앞"처럼 넓은 이름 → 좁은 이름 순이라 뒤가 학생이 탈 곳), 같으면 더 긴 것.
         * 두 글자 이상이면 별칭의 앞부분만 말해도 맞지만("해오름"), 통째로 맞는 이름이 있으면 그쪽이 먼저다
         * ("조선대"는 해오름관의 앞부분이 아니라 정문의 별칭).
         */
        public Optional<Stop> find(String said) {
            String s = squeeze(said);
            if (s.isEmpty()) {
                return Optional.empty();
            }
            Stop best = null;
            int bestScore = 0;
            for (Stop stop : stops) {
                for (String alias : stop.names()) {
                    String a = squeeze(alias);
                    int at = a.isEmpty() ? -1 : s.lastIndexOf(a);
                    // 통째로 맞음: (끝나는 위치, 길이) 순. 앞부분만 맞음은 그보다 늘 낮다
                    int score = at >= 0 ? (at + a.length()) * 1000 + a.length()
                            : !a.isEmpty() && s.length() >= 2 && a.startsWith(s) ? s.length() : 0;
                    if (score > bestScore) {
                        best = stop;
                        bestScore = score;
                    }
                }
            }
            return Optional.ofNullable(best);
        }

        private static String squeeze(String text) {
            return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * 학생이 고르는 정류장 하나. 길 양쪽(방향)은 API 정류소 ID가 따로라 sides로 둔다.
     *
     * @param name    답에 쓰는 이름 (예: "조선대공과대학")
     * @param aliases 학생이 부르는 다른 이름 (예: "공대", "공과대학")
     * @param sides   방향별 정류소
     */
    public record Stop(String name, List<String> aliases, List<Side> sides) {

        public Stop {
            if (name == null || name.isBlank() || sides == null || sides.isEmpty()) {
                throw new IllegalArgumentException("시내버스 정류장은 이름과 방향(sides)이 있어야 해요: " + name);
            }
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
            sides = List.copyOf(sides);
        }

        List<String> names() {
            List<String> all = new ArrayList<>(aliases);
            all.add(name);
            return all;
        }
    }

    /**
     * @param busstopId API가 쓰는 정류소 ID (BUSSTOP_ID). 표지판 번호와 다른 체계
     * @param arsId     정류장 표지판 번호 (광주 버스 앱에서 이 번호로 찾을 수 있다)
     * @param toward    이 방향의 다음 정류장 (정류소 정보의 NEXT_BUSSTOP)
     */
    public record Side(String busstopId, String arsId, String toward) {

        public Side {
            if (busstopId == null || busstopId.isBlank()) {
                throw new IllegalArgumentException("정류소 ID(busstop-id)가 비었어요");
            }
            busstopId = busstopId.strip();
        }
    }

    /** 학기 중·방학 중. 학교 공지가 둘을 나눠 적는다 */
    public enum Season { SEMESTER, VACATION }

    /**
     * @param basis  답에 꼭 붙이는 한 줄 (시간표 기준이라 늦거나 빠를 수 있다)
     * @param season   지금 학기 중인지 방학 중인지. 노선의 season과 맞는 것만 쓴다. 비면 학기 중
     * @param holidays 공휴일 (YYYY-MM-DD). 학교 공지: 공휴일에는 전 노선 운행하지 않는다. 요일과 달리 해마다 바뀌어 설정값으로 둔다
     * @param routes   노선별 시간표. 비어 있으면 도구가 "시간표가 아직 없어요"로 답한다 (지어내지 않게)
     */
    public record Shuttle(String basis, Season season, List<java.time.LocalDate> holidays, List<Route> routes) {

        public Shuttle {
            basis = basis == null || basis.isBlank()
                    ? "학교가 정한 시간표 기준이에요. 실시간 위치가 아니라 조금 늦거나 빠를 수 있어요." : basis;
            season = season == null ? Season.SEMESTER : season;
            holidays = holidays == null ? List.of() : List.copyOf(holidays);
            routes = routes == null ? List.of() : List.copyOf(routes);
        }

        public boolean holiday(java.time.LocalDate day) {
            return holidays.contains(day);
        }
    }

    /**
     * @param name       노선 이름 (예: "본관 순환 버스")
     * @param stop       운행 구간 또는 타는 곳 (공지에 적힌 그대로)
     * @param season     이 시간표를 쓰는 때. 비면 학기 중·방학 중 모두
     * @param days       운행 요일. 비면 월~금
     * @param departures 정해진 출발 시각 (HH:mm)
     * @param windows    시간대 운행 (공지가 "07:40~17:00 수시", "17:00~18:45 15분 간격"처럼 적은 것)
     */
    public record Route(String name, String stop, Season season, List<DayOfWeek> days, List<LocalTime> departures,
                        List<Window> windows) {

        public Route {
            days = days == null || days.isEmpty()
                    ? List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
                    : List.copyOf(days);
            windows = windows == null ? List.of() : windows.stream().sorted(java.util.Comparator.comparing(Window::from)).toList();
            List<LocalTime> all = new ArrayList<>(departures == null ? List.of() : departures);
            windows.forEach(w -> all.addAll(w.departures()));
            departures = all.stream().distinct().sorted().toList();
        }

        /** 이 시각에 걸친, 간격이 없는 시간대 ("수시 운행" 등). 없으면 null */
        public Window runningAt(LocalTime t) {
            return windows.stream().filter(w -> w.every() == null && !t.isBefore(w.from()) && t.isBefore(w.to()))
                    .findFirst().orElse(null);
        }

        /** t 뒤에 시작하는 첫 시각 없는 시간대 (예: 07:00에 본 "07:40~17:00 수시 운행"). 없으면 null */
        public Window upcomingAfter(LocalTime t) {
            return windows.stream().filter(w -> w.every() == null && w.from().isAfter(t)).findFirst().orElse(null);
        }

        public boolean runs(Season now) {
            return season == null || season == now;
        }
    }

    /**
     * @param from  시작 (HH:mm)
     * @param to    끝 (HH:mm)
     * @param every 배차 간격. 있으면 from부터 to까지 이 간격의 출발 시각으로 펼친다. 없으면 "수시 운행"처럼 시각 없이 안내만
     * @param note  학생에게 그대로 전할 말 (예: "수시 운행(5~10분 간격)", "본관 버스 이용")
     */
    public record Window(LocalTime from, LocalTime to, Duration every, String note) {

        public Window {
            if (from == null || to == null || to.isBefore(from)) {
                throw new IllegalArgumentException("셔틀 시간대는 from ≤ to여야 해요: " + from + "~" + to);
            }
            // 하루 이상이면 LocalTime 덧셈이 같은 시각으로 돌아와 펼치기가 끝나지 않는다
            if (every != null && (every.isZero() || every.isNegative() || every.compareTo(Duration.ofDays(1)) >= 0)) {
                throw new IllegalArgumentException("셔틀 배차 간격은 0보다 크고 하루보다 짧아야 해요: " + every);
            }
        }

        /**
         * 정확한 시각 없이 자주 다니는 시간대("수시 운행(5~10분 간격)")인지. 같은 시각 없는 시간대라도 "본관 버스 이용",
         * "저녁 시간" 같은 안내는 차가 오는 게 아니라서 아니다. 공지 문구를 그대로 note에 두기 때문에 글자로 가른다
         */
        public boolean frequent() {
            return every == null && note != null && note.contains("수시");
        }

        /** 간격 운행이면 from, from+every, … ≤ to. 아니면 빈 목록 */
        List<LocalTime> departures() {
            if (every == null) {
                return List.of();
            }
            List<LocalTime> out = new ArrayList<>();
            for (LocalTime t = from; !t.isAfter(to); t = t.plus(every)) {
                out.add(t);
                if (t.plus(every).isBefore(t)) { // 자정을 넘기면 멈춘다
                    break;
                }
            }
            return out;
        }

        /** "07:40~17:00 수시 운행(5~10분 간격)" */
        public String text() {
            String range = "%02d:%02d~%02d:%02d".formatted(from.getHour(), from.getMinute(), to.getHour(), to.getMinute());
            return note == null || note.isBlank() ? range : range + " " + note;
        }
    }
}
