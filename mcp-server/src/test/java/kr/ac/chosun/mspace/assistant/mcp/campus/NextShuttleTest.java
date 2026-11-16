package kr.ac.chosun.mspace.assistant.mcp.campus;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusShuttle;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.NextShuttle;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.ShuttleTimes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 실제 학교 시간표(application.yml)로 "다음 셔틀 하나"와 "늦어도 탈 셔틀"을 구간 경계마다 본다. 2026-11-16은 월요일 */
class NextShuttleTest {

    static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
    static final CampusShuttle SHUTTLE = new CampusShuttle(SchoolTimetable.props(), Clock.system(ZoneId.of("Asia/Seoul")));

    static Optional<NextShuttle> at(String hhmmss) {
        return SHUTTLE.nextAt(MONDAY.atTime(LocalTime.parse(hhmmss)));
    }

    @ParameterizedTest(name = "{0} → {1} {2} ({3}분)")
    @CsvSource({
            // 수시 운행 끝(17:00) 직전: 정해진 17:00 차(1분)가 수시(5분으로 침)보다 빠르다. 같은 17:00이면 설정 순서(본관)
            "16:59:00, 본관 순환, 17:00, 1",
            // 수시 운행 중이라도 2분 뒤 정해진 차(사회과학관 12:30~13:00 10분 간격)가 있으면 그 차
            "12:38:00, 사회과학관, 12:40, 2",
            // 17:00 정각: 본관 15분 간격 운행 첫 차. 수시 운행 [07:40, 17:00)은 17:00을 포함하지 않는다
            "17:00:00, 본관 순환, 17:00, 0",
            // 17:00:30: 이미 떠난 17:00 차는 안내하지 않는다 (초까지 비교). 글로벌하우스 17:10이 가장 빠르다
            "17:00:30, 글로벌하우스, 17:10, 9",
            // 18:45: 15분 간격 운행의 마지막 차
            "18:45:00, 본관 순환, 18:45, 0",
            // 18:45 직후: 저녁 쉬는 시간이라 20:00까지 없다
            "18:46:00, 본관 순환, 20:00, 74",
            "20:00:00, 본관 순환, 20:00, 0",
            // 23:00: 그날 마지막 차
            "23:00:00, 본관 순환, 23:00, 0"
    })
    @DisplayName("구간 경계마다 가장 먼저 오는 셔틀 하나")
    void boundaries(String time, String route, String nextAt, int inMinutes) {
        // when
        NextShuttle s = at(time).orElseThrow();

        // then
        assertThat(s.route()).isEqualTo(route);
        assertThat(s.nextAt()).isEqualTo(nextAt);
        assertThat(s.inMinutes()).isEqualTo(inMinutes);
        assertThat(s.note()).isNull();
    }

    @Test
    @DisplayName("수시 운행(07:40~17:00) 중에는 시각을 지어내지 않고 \"5~10분 간격으로 와요\"만")
    void frequent() {
        // when: 11:20, 사회과학관(10:30~11:10)·글로벌하우스(10:20~11:20) 다음 차는 12:30·12:40
        NextShuttle s = at("11:21:00").orElseThrow();

        // then
        assertThat(s).isEqualTo(new NextShuttle("본관 순환", null, null, "5~10분 간격으로 와요"));
    }

    @Test
    @DisplayName("수시 운행 시작 직전(07:39)에는 1분 뒤 시작하는 본관 수시 운행을 안내한다 (사회과학관 08:20이 아니라)")
    void beforeFrequentStarts() {
        // given: 본관 수시 운행은 07:40부터
        String when = "07:39:00";

        // when
        NextShuttle s = at(when).orElseThrow();

        // then
        assertThat(s).isEqualTo(new NextShuttle("본관 순환", "07:40", 1, "5~10분 간격으로 와요"));
    }

    @Test
    @DisplayName("23:00 뒤에는 남은 셔틀이 없다")
    void noneLeft() {
        assertThat(at("23:00:01")).isEmpty();
    }

    @Test
    @DisplayName("공휴일(12/25)은 전 노선 운행 없음: 다음 셔틀도 없고 campus_shuttle은 HOLIDAY")
    void holiday() {
        // given: 2026-12-25 금요일
        LocalDate christmas = LocalDate.of(2026, 12, 25);

        // when
        Optional<NextShuttle> next = SHUTTLE.nextAt(christmas.atTime(17, 8));
        ShuttleTimes times = SHUTTLE.next(christmas, LocalTime.of(17, 8));

        // then
        assertThat(next).isEmpty();
        assertThat(times.code()).isEqualTo("HOLIDAY");
        assertThat(times.routes()).isEmpty();
        assertThat(times.note()).contains("공휴일");
    }

    @Test
    @DisplayName("주말(토)은 운행 요일이 아니라 없다")
    void weekend() {
        assertThat(SHUTTLE.nextAt(LocalDate.of(2026, 11, 21).atTime(12, 0))).isEmpty();
    }

    @Test
    @DisplayName("아침: 첫 수업 15분 전(08:45)이 수시 운행 안이면 시각 없이 그 노선")
    void morningFrequent() {
        // when
        NextShuttle s = SHUTTLE.latestBy(MONDAY.atTime(8, 45), MONDAY.atTime(8, 0)).orElseThrow();

        // then
        assertThat(s.route()).isEqualTo("본관 순환");
        assertThat(s.nextAt()).isNull();
    }

    @Test
    @DisplayName("늦어도 탈 셔틀: 20:35까지면 20:20 본관 (지금 19:00부터 80분 뒤)")
    void latestFixed() {
        // when
        NextShuttle s = SHUTTLE.latestBy(MONDAY.atTime(20, 35), MONDAY.atTime(19, 0)).orElseThrow();

        // then
        assertThat(s).isEqualTo(new NextShuttle("본관 순환", "20:20", 80, null));
    }

    @Test
    @DisplayName("늦어도 탈 셔틀: 마감이 이미 지났으면 없다")
    void latestPassed() {
        assertThat(SHUTTLE.latestBy(MONDAY.atTime(8, 45), MONDAY.atTime(9, 0))).isEmpty();
    }

    @Test
    @DisplayName("방학: 본관 08:20~09:00 10분 간격 뒤 매시 45분 (09:01 → 09:45)")
    void vacation() {
        // given
        CampusProperties school = SchoolTimetable.props();
        var shuttle = new CampusProperties.Shuttle(school.shuttle().basis(), CampusProperties.Season.VACATION,
                school.shuttle().holidays(), school.shuttle().routes().stream().filter(r -> r.name().startsWith("본관")).toList());
        var vacation = new CampusShuttle(new CampusProperties(null, shuttle, null), Clock.systemUTC());

        // when
        NextShuttle s = vacation.nextAt(MONDAY.atTime(9, 1)).orElseThrow();

        // then
        assertThat(s).isEqualTo(new NextShuttle("본관 순환", "09:45", 44, null));
        assertThat(vacation.nextAt(MONDAY.atTime(8, 50)).orElseThrow().nextAt()).isEqualTo("08:50");
    }

    @Test
    @DisplayName("방학: 실제 설정에서는 본관만 남고 사회과학관·글로벌하우스는 빠진다 (11:00 → 본관 11:45)")
    void vacationOnlyMainLoop() {
        // given
        CampusProperties school = SchoolTimetable.props();
        var shuttle = new CampusProperties.Shuttle(school.shuttle().basis(), CampusProperties.Season.VACATION,
                school.shuttle().holidays(), school.shuttle().routes());
        var vacation = new CampusShuttle(new CampusProperties(null, shuttle, null), Clock.systemUTC());

        // when
        ShuttleTimes times = vacation.next(MONDAY, LocalTime.of(11, 0));

        // then
        assertThat(times.routes()).extracting(ShuttleTimes.RouteTimes::name).containsExactly("본관 순환 버스");
        assertThat(vacation.nextAt(MONDAY.atTime(11, 0))).contains(new NextShuttle("본관 순환", "11:45", 45, null));
    }
}
