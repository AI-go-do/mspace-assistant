package kr.ac.chosun.mspace.assistant.mcp.campus;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.BusArrivalPort;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.BusArrivals;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusShuttle;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CityBus;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.Forecast;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBrief;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBrief.Mode;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBriefProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBriefService;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.NextShuttle;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.WeatherPort;
import kr.ac.chosun.mspace.assistant.mcp.common.UserCredential;
import kr.ac.chosun.mspace.assistant.mcp.schedule.adapter.out.memory.InMemoryScheduleRepository;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.MySchedule;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.ScheduleProperties;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.ScheduleRepository;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.Timetable;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.WeeklyClass;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 나갈 때 안내: 실제 학교 셔틀 시간표 + 가짜 시내버스·날씨. 2026-11-16(월) 서울 시각 기준.
 * 외부 호출 제한은 테스트를 빨리 돌리려고 300ms로 줄였다(운영 2초).
 */
class LeaveBriefServiceTest {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
    static final UserCredential ME = new UserCredential(Map.of("X-User-Id", "student-1"));
    static final List<BusArrivals.Bus> TWO_BUSES = List.of(new BusArrivals.Bus("금남57", 4, 2), new BusArrivals.Bus("419", 9, 5));

    static Clock at(LocalTime t) {
        return Clock.fixed(MONDAY.atTime(t).atZone(SEOUL).toInstant(), SEOUL);
    }

    static Forecast forecast(Integer nowCode, Integer dayCode, Integer pop) {
        return new Forecast(10.0, nowCode, List.of(new Forecast.Day(MONDAY, dayCode, 5.0, 14.0, pop),
                new Forecast.Day(MONDAY.plusDays(1), 0, 4.0, 13.0, 0)));
    }

    /** 키가 있는(연결된) 시내버스 설정 + 실제 학교 셔틀 시간표 */
    static CampusProperties campus() {
        CampusProperties school = SchoolTimetable.props();
        return new CampusProperties(school.weather(), school.shuttle(),
                new CampusProperties.CityBus("test-key", null, null, school.cityBus().stops(), null, null));
    }

    /** 테스트마다 만든 서비스의 스레드 풀을 끝나면 닫는다 */
    static final List<LeaveBriefService> CREATED = new java.util.concurrent.CopyOnWriteArrayList<>();

    @AfterEach
    void closePools() {
        CREATED.forEach(LeaveBriefService::destroy);
        CREATED.clear();
    }

    static LeaveBriefService service(Clock clock, BusArrivalPort bus, WeatherPort weather, ScheduleRepository schedules) {
        CampusProperties campus = campus();
        var props = new LeaveBriefProperties(Duration.ofMillis(300), null, null, 0);
        return track(new LeaveBriefService(new CampusShuttle(campus, clock), new CityBus(campus, bus, clock), weather, campus, props,
                new MySchedule(schedules, new ScheduleProperties(null, 30, 30, 0, 0, 0, null), clock), clock));
    }

    static LeaveBriefService track(LeaveBriefService service) {
        CREATED.add(service);
        return service;
    }

    static LeaveBriefService service(Clock clock, BusArrivalPort bus, WeatherPort weather) {
        return service(clock, bus, weather, new InMemoryScheduleRepository());
    }

    @Test
    @DisplayName("명세 예시: 셔틀·시내버스·비를 한 문장으로 (17:08, 글로벌하우스 17:10이 가장 빠름)")
    void allThree() {
        // given
        var service = service(at(LocalTime.of(17, 8)), id -> Optional.of(TWO_BUSES), () -> Optional.of(forecast(61, 61, 70)));

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.mode()).isEqualTo("LEAVE");
        assertThat(b.at()).isEqualTo(OffsetDateTime.parse("2026-11-16T17:08:00+09:00"));
        assertThat(b.shuttle()).isEqualTo(new NextShuttle("글로벌하우스", "17:10", 2, null));
        assertThat(b.cityBus()).containsExactly(new LeaveBrief.Bus("금남57", 4, "종점"), new LeaveBrief.Bus("419", 9, "종점"));
        assertThat(b.weather()).isEqualTo(new LeaveBrief.Weather("RAIN", 70));
        assertThat(b.message()).isEqualTo("글로벌하우스 셔틀은 2분 뒤(17:10)에 와요. 조선대해오름관 정류장에 금남57번이 4분 뒤, 419번이 9분 뒤 도착해요. "
                + "지금 비가 오고 있어요. 우산 꼭 챙기세요.");
    }

    @Test
    @DisplayName("맑으면 날씨 문장을 넣지 않는다 (weather 값은 그대로 준다)")
    void clear() {
        // given
        var service = service(at(LocalTime.of(18, 40)), id -> Optional.of(List.of()), () -> Optional.of(forecast(0, 0, 10)));

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.weather()).isEqualTo(new LeaveBrief.Weather("NONE", 10));
        assertThat(b.cityBus()).isEmpty();
        assertThat(b.message()).isEqualTo("본관 순환 셔틀은 5분 뒤(18:45)에 와요.");
    }

    @Test
    @DisplayName("비는 안 오지만 비 올 확률이 기준(50%) 이상이면 우산 한 줄")
    void rainChance() {
        // given
        var service = service(at(LocalTime.of(18, 40)), id -> Optional.empty(), () -> Optional.of(forecast(3, 3, 60)));

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.message()).endsWith("비 올 확률이 60%예요. 우산을 챙기면 좋아요.");
    }

    @Test
    @DisplayName("수시 운행 중이면 \"5~10분 간격으로 와요\"")
    void frequent() {
        // given
        var service = service(at(LocalTime.of(11, 21)), id -> Optional.empty(), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.shuttle().nextAt()).isNull();
        assertThat(b.message()).isEqualTo("본관 순환 셔틀은 5~10분 간격으로 와요.");
    }

    @Test
    @DisplayName("시내버스 API가 예외를 던져도 셔틀·날씨로 문장을 만든다")
    void busThrows() {
        // given
        BusArrivalPort broken = id -> {
            throw new IllegalStateException("BIS down");
        };
        var service = service(at(LocalTime.of(17, 8)), broken, () -> Optional.of(forecast(61, 61, 70)));

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.cityBus()).isNull();
        assertThat(b.message()).doesNotContain("정류장").contains("17:10", "비가 오고");
    }

    @Test
    @DisplayName("날씨 서버가 제한 시간(300ms)을 넘기면 날씨만 빼고 그 시간 안에 답한다")
    void weatherTimeout() {
        // given
        WeatherPort slow = () -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Optional.of(forecast(61, 61, 90));
        };
        var service = service(at(LocalTime.of(17, 8)), id -> Optional.of(TWO_BUSES), slow);

        // when
        long started = System.nanoTime();
        LeaveBrief b = service.brief(ME, null, null, null);
        long tookMs = (System.nanoTime() - started) / 1_000_000;

        // then
        assertThat(tookMs).isLessThan(1_500);
        assertThat(b.weather()).isNull();
        assertThat(b.cityBus()).hasSize(2);
        assertThat(b.message()).doesNotContain("비");
    }

    @Test
    @DisplayName("두 외부 호출은 동시에 나간다: 각각 250ms 걸려도 제한(300ms) 안에 둘 다 받는다")
    void parallel() {
        // given
        BusArrivalPort bus = id -> {
            sleep(250);
            return Optional.of(TWO_BUSES);
        };
        WeatherPort weather = () -> {
            sleep(250);
            return Optional.of(forecast(61, 61, 70));
        };

        // when
        LeaveBrief b = service(at(LocalTime.of(17, 8)), bus, weather).brief(ME, null, null, null);

        // then
        assertThat(b.cityBus()).isNotNull();
        assertThat(b.weather()).isNotNull();
    }

    @Test
    @DisplayName("기준 시각이 지금이 아니면(내일 아침) 실시간 시내버스는 부르지도 넣지도 않는다")
    void futureSkipsBus() {
        // given
        AtomicInteger calls = new AtomicInteger();
        BusArrivalPort bus = id -> {
            calls.incrementAndGet();
            return Optional.of(TWO_BUSES);
        };
        var service = service(at(LocalTime.of(17, 8)), bus, () -> Optional.of(forecast(0, 61, 80)));

        // when
        LeaveBrief b = service.brief(ME, OffsetDateTime.parse("2026-11-16T20:05:00+09:00"), Mode.LEAVE, null);

        // then
        assertThat(calls).hasValue(0);
        assertThat(b.cityBus()).isNull();
        assertThat(b.shuttle()).isEqualTo(new NextShuttle("본관 순환", "20:20", 15, null));
        assertThat(b.message()).isEqualTo("본관 순환 셔틀은 15분 뒤(20:20)에 와요. 비 소식이 있어요. 우산 챙기세요.");
    }

    @Test
    @DisplayName("공휴일(12/25)에는 셔틀 null, 셔틀 문장 없음")
    void holiday() {
        // given
        Clock christmas = Clock.fixed(Instant.parse("2026-12-25T08:08:00Z"), SEOUL);
        var service = service(christmas, id -> Optional.of(TWO_BUSES), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.shuttle()).isNull();
        assertThat(b.message()).isEqualTo("조선대해오름관 정류장에 금남57번이 4분 뒤, 419번이 9분 뒤 도착해요.");
    }

    @Test
    @DisplayName("셋 다 없으면 빈 문장 대신 안내할 정보가 없다고 한다")
    void nothing() {
        // given: 23:30, 버스·날씨 실패
        var service = service(at(LocalTime.of(23, 30)), id -> Optional.empty(), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.shuttle()).isNull();
        assertThat(b.cityBus()).isNull();
        assertThat(b.weather()).isNull();
        assertThat(b.message()).isEqualTo("지금 안내할 셔틀·버스·날씨 정보가 없어요.");
    }

    @Test
    @DisplayName("지금 시각 예보 칸이 없으면 그날 비 예보를 \"지금 비가 와요\"가 아니라 \"비 소식\"으로")
    void noNowCode() {
        // given: 지금 칸 없음(nowCode null), 그날 대표 비
        var service = service(at(LocalTime.of(18, 40)), id -> Optional.empty(), () -> Optional.of(forecast(null, 61, 70)));

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.weather()).isEqualTo(new LeaveBrief.Weather("RAIN", 70));
        assertThat(b.message()).endsWith("비 소식이 있어요. 우산 챙기세요.").doesNotContain("지금 비가");
    }

    @Test
    @DisplayName("수시 운행 시작 전(07:35)이면 \"07:40부터 5~10분 간격으로 와요\"")
    void beforeFrequent() {
        // given
        var service = service(at(LocalTime.of(7, 35)), id -> Optional.empty(), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, null);

        // then
        assertThat(b.message()).isEqualTo("본관 순환 셔틀은 07:40부터 5~10분 간격으로 와요.");
    }

    @Test
    @DisplayName("타는 곳(공대)을 주면 그 정류장 양쪽 방향을 합쳐 남은 분 순으로, API에는 정류소 ID만")
    void stopBothSides() {
        // given: 공대 앞 1234(→조선대)·4273(→남광주역)
        java.util.Set<String> asked = java.util.concurrent.ConcurrentHashMap.newKeySet();
        BusArrivalPort bus = id -> {
            asked.add(id);
            return Optional.of(id.equals("1234") ? List.of(new BusArrivals.Bus("01", 7, 3))
                    : List.of(new BusArrivals.Bus("45", 2, 1)));
        };
        var service = service(at(LocalTime.of(18, 40)), bus, Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, "공대 앞");

        // then
        assertThat(asked).containsExactlyInAnyOrder("1234", "4273");
        assertThat(b.busStop()).isEqualTo("조선대공과대학");
        assertThat(b.cityBus()).containsExactly(new LeaveBrief.Bus("45", 2, "남광주역"), new LeaveBrief.Bus("01", 7, "조선대"));
        assertThat(b.message()).endsWith("조선대공과대학 정류장에 45번이 2분 뒤, 01번이 7분 뒤 도착해요.");
    }

    @Test
    @DisplayName("목록 밖 정류장이면 시내버스는 null, 지어내지 않는다")
    void unknownStop() {
        // given
        var service = service(at(LocalTime.of(18, 40)), id -> Optional.of(TWO_BUSES), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, null, "서울역");

        // then
        assertThat(b.cityBus()).isNull();
        assertThat(b.busStop()).isNull();
        assertThat(b.message()).doesNotContain("정류장");
    }

    static ScheduleRepository mondayClasses(String start, String end) {
        var repo = new InMemoryScheduleRepository();
        repo.save("u:student-1", new Timetable(List.of(
                new WeeklyClass(DayOfWeek.MONDAY, LocalTime.parse(start), LocalTime.parse(end), "자료구조")), null));
        return repo;
    }

    @Test
    @DisplayName("아침: 09:00 첫 수업 → 08:45가 수시 운행 안이라 \"08:45 전에 타세요\"")
    void morning() {
        // given
        var service = service(at(LocalTime.of(7, 50)), id -> Optional.of(List.of()), () -> Optional.of(forecast(0, 0, 0)),
                mondayClasses("09:00", "10:15"));

        // when
        LeaveBrief b = service.brief(ME, null, Mode.MORNING, null);

        // then
        assertThat(b.classAt()).isEqualTo("09:00");
        assertThat(b.message()).isEqualTo("09:00 첫 수업이면 본관 순환 셔틀이 5~10분 간격으로 다니니 08:45 전에 타세요.");
    }

    @Test
    @DisplayName("아침: 수업을 모르면 셔틀은 비우고 그렇다고 말한다")
    void morningNoClass() {
        // given
        var service = service(at(LocalTime.of(7, 50)), id -> Optional.empty(), Optional::empty);

        // when
        LeaveBrief b = service.brief(ME, null, Mode.MORNING, null);

        // then
        assertThat(b.shuttle()).isNull();
        assertThat(b.message()).isEqualTo("이 날은 입력한 수업이 없어요.");
    }

    @Test
    @DisplayName("마지막 수업: 18:35에 끝나면 그 시각 기준 다음 셔틀 18:45")
    void lastClass() {
        // given: 지금 18:33, 수업 끝 18:35
        var service = service(at(LocalTime.of(18, 33)), id -> Optional.of(TWO_BUSES), () -> Optional.of(forecast(0, 0, 0)),
                mondayClasses("17:00", "18:35"));

        // when
        LeaveBrief b = service.brief(ME, null, Mode.LAST_CLASS, null);

        // then
        assertThat(b.classAt()).isEqualTo("18:35");
        assertThat(b.at()).isEqualTo(OffsetDateTime.parse("2026-11-16T18:35:00+09:00"));
        assertThat(b.message()).isEqualTo("마지막 수업이 18:35에 끝나요. 본관 순환 셔틀은 10분 뒤(18:45)에 와요. "
                + "조선대해오름관 정류장에 금남57번이 4분 뒤, 419번이 9분 뒤 도착해요.");
    }

    @Test
    @DisplayName("시간표 저장소(Redis)가 죽어도 셔틀·버스·날씨는 준다")
    void scheduleDown() {
        // given
        ScheduleRepository down = new InMemoryScheduleRepository() {
            @Override
            public Optional<Timetable> find(String studentKey) {
                throw new ScheduleRepository.Unavailable();
            }
        };
        var service = service(at(LocalTime.of(18, 40)), id -> Optional.empty(), Optional::empty, down);

        // when
        LeaveBrief b = service.brief(ME, null, Mode.LAST_CLASS, null);

        // then
        assertThat(b.message()).isEqualTo("시간표를 불러오지 못했어요. 본관 순환 셔틀은 5분 뒤(18:45)에 와요.");
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
