package kr.ac.chosun.mspace.assistant.mcp.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.BusArrivals;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CityBus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 시내버스 도착: 타는 곳 고르기, 키가 없을 때·실패할 때 지어내지 않는지 */
class CityBusTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-13T05:30:00Z"), ZoneId.of("UTC"));

    /** 11/16 dev로 확인한 학교 근처 정류장 셋 (설정과 같은 모양) */
    static final List<CampusProperties.Stop> STOPS = List.of(
            new CampusProperties.Stop("조선대해오름관", List.of("해오름관", "IT융합대학"),
                    List.of(new CampusProperties.Side("6724", "1181", "종점"))),
            new CampusProperties.Stop("조선대(정문)", List.of("조선대", "정문", "조선대학교"),
                    List.of(new CampusProperties.Side("1230", "1047", "서남동주민센터"),
                            new CampusProperties.Side("1231", "1048", "살레시오여고"))),
            new CampusProperties.Stop("조선대공과대학", List.of("공과대학", "공대"),
                    List.of(new CampusProperties.Side("1234", "1148", "조선대"),
                            new CampusProperties.Side("4273", "1183", "남광주역"))));

    static CampusProperties props(String key) {
        return new CampusProperties(null, null, new CampusProperties.CityBus(key, null, null, STOPS, null, null));
    }

    @Test
    @DisplayName("학생 말에서 정류장을 고른다: 가장 길게 맞는 이름 (\"조선대공과대학\"은 정문이 아니라 공과대학)")
    void findStop() {
        // given
        CampusProperties.CityBus bus = props("k").cityBus();

        // when / then
        assertThat(bus.find("조선대 공과대학 앞이요")).map(CampusProperties.Stop::name).hasValue("조선대공과대학");
        assertThat(bus.find("공대")).map(CampusProperties.Stop::name).hasValue("조선대공과대학");
        assertThat(bus.find("정문에서 타")).map(CampusProperties.Stop::name).hasValue("조선대(정문)");
        assertThat(bus.find("조선대")).map(CampusProperties.Stop::name).hasValue("조선대(정문)");
        assertThat(bus.find("해오름")).map(CampusProperties.Stop::name).hasValue("조선대해오름관");
        assertThat(bus.find("it융합대학")).map(CampusProperties.Stop::name).hasValue("조선대해오름관");
        assertThat(bus.find("조선대학교 공과대학 앞")).map(CampusProperties.Stop::name).hasValue("조선대공과대학");
        assertThat(bus.find("조선대학교 정문")).map(CampusProperties.Stop::name).hasValue("조선대(정문)");
        assertThat(bus.find("광주역")).isEmpty();
        assertThat(bus.find("관")).isEmpty();
    }

    @Test
    @DisplayName("타는 곳을 말하지 않으면 API를 부르지 않고 \"어디서 타세요?\"(STOP_REQUIRED)")
    void asksStop() {
        // given
        List<String> called = new ArrayList<>();

        // when
        BusArrivals a = new CityBus(props("k"), id -> {
            called.add(id);
            return Optional.of(List.of());
        }, CLOCK).now(" ");

        // then
        assertThat(called).isEmpty();
        assertThat(a.code()).isEqualTo("STOP_REQUIRED");
        assertThat(a.note()).isEqualTo("어디서 타세요?");
    }

    @Test
    @DisplayName("목록에 없는 곳이면 지어내지 않고 UNKNOWN_STOP과 볼 수 있는 정류장")
    void unknownStop() {
        // when
        BusArrivals a = new CityBus(props("k"), id -> Optional.of(List.of()), CLOCK).now("광주역");

        // then
        assertThat(a.code()).isEqualTo("UNKNOWN_STOP");
        assertThat(a.directions()).isEmpty();
        assertThat(a.note()).contains("조선대해오름관·조선대(정문)·조선대공과대학");
    }

    @Test
    @DisplayName("정류장의 두 방향을 각각 불러 방향별로 돌려준다")
    void bothDirections() {
        // given
        List<String> called = new ArrayList<>();

        // when
        BusArrivals a = new CityBus(props("k"), id -> {
            called.add(id);
            return Optional.of(id.equals("1234") ? List.of(new BusArrivals.Bus("01", 4, 2)) : List.of());
        }, CLOCK).now("공대 앞");

        // then
        assertThat(called).containsExactly("1234", "4273");
        assertThat(a.stop()).isEqualTo("조선대공과대학");
        assertThat(a.code()).isNull();
        assertThat(a.directions()).extracting("toward", "arsId").containsExactly(
                org.assertj.core.groups.Tuple.tuple("조선대", "1148"), org.assertj.core.groups.Tuple.tuple("남광주역", "1183"));
        assertThat(a.directions().get(0).buses()).extracting("line").containsExactly("01");
        assertThat(a.note()).contains("광주 버스정보 기준");
    }

    @Test
    @DisplayName("키가 없으면 API를 부르지 않고 \"아직 연결 전\"")
    void notConnected() {
        // given
        List<String> called = new ArrayList<>();

        // when
        BusArrivals a = new CityBus(props(""), id -> {
            called.add(id);
            return Optional.of(List.of());
        }, CLOCK).now("공대");

        // then
        assertThat(called).isEmpty();
        assertThat(a.code()).isEqualTo("NOT_CONNECTED");
        assertThat(a.note()).contains("아직 연결 전");
        assertThat(a.directions()).isEmpty();
    }

    @Test
    @DisplayName("모든 방향의 API가 실패하면 BUS_UNAVAILABLE과 표지판 번호, 버스를 지어내지 않는다")
    void unavailable() {
        // when
        BusArrivals a = new CityBus(props("k"), id -> Optional.empty(), CLOCK).now("정문");

        // then
        assertThat(a.code()).isEqualTo("BUS_UNAVAILABLE");
        assertThat(a.directions()).allSatisfy(d -> assertThat(d.buses()).isEmpty());
        assertThat(a.note()).contains("조선대(정문)", "1047·1048");
    }

    @Test
    @DisplayName("한 방향만 실패하면 그 방향만 BUS_UNAVAILABLE, 다른 방향은 그대로")
    void oneSideDown() {
        // when
        BusArrivals a = new CityBus(props("k"),
                id -> id.equals("1230") ? Optional.empty() : Optional.of(List.of(new BusArrivals.Bus("급행03", 2, 1))),
                CLOCK).now("정문");

        // then
        assertThat(a.code()).isNull();
        assertThat(a.directions()).extracting("code").containsExactly("BUS_UNAVAILABLE", null);
        assertThat(a.directions().get(1).buses()).extracting("line").containsExactly("급행03");
    }

    @Test
    @DisplayName("한 방향은 0건, 다른 방향은 실패면 \"버스 없음\"으로 말하지 않고 확인 못 한 방향을 같이 알린다")
    void noneButOneSideDown() {
        // when
        BusArrivals a = new CityBus(props("k"), id -> id.equals("1230") ? Optional.empty() : Optional.of(List.of()), CLOCK)
                .now("정문");

        // then
        assertThat(a.code()).isNull();
        assertThat(a.note()).contains("확인하지 못했어요").doesNotContain("이 정류장으로 오고 있는 버스가 없어요");
    }

    @Test
    @DisplayName("오는 버스가 없으면 정상(code 없음)이고 \"오고 있는 버스가 없어요\"")
    void none() {
        // when
        BusArrivals a = new CityBus(props("k"), id -> Optional.of(List.of()), CLOCK).now("해오름관");

        // then
        assertThat(a.code()).isNull();
        assertThat(a.note()).contains("오고 있는 버스가 없어요");
        assertThat(a.measuredAt()).hasToString("2026-11-13T14:30+09:00");
    }

    @Test
    @DisplayName("키가 있으면 http 주소를 막는다 (키가 평문으로 나가지 않게). 로컬 가짜 서버만 예외")
    void httpsOnlyWithKey() {
        // when / then
        assertThatThrownBy(() -> new CampusProperties.CityBus("k", "http://apis.data.go.kr/6290000/gj_bis", null, STOPS, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        for (String bad : List.of("http://localhost.example.com", "http://127.0.0.1.evil.net", "http://localhost@evil.net", "ftp://localhost")) {
            assertThatThrownBy(() -> new CampusProperties.CityBus("k", bad, null, STOPS, null, null))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new CampusProperties.CityBus("k", "http://localhost:8089", null, STOPS, null, null).connected()).isTrue();
        assertThat(new CampusProperties.CityBus("", "http://apis.data.go.kr", null, STOPS, null, null).connected()).isFalse();
        assertThat(new CampusProperties.CityBus("k", null, null, List.of(), null, null).connected()).isFalse();
    }
}
