package kr.ac.chosun.mspace.assistant.mcp.campus.adapter.out.kma;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.Forecast;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 기상청 단기예보 응답 해석: 오늘·내일 최저·최고·비 확률·대표 날씨, 지금 기온, 오류 응답 */
class KmaWeatherClientTest {

    final KmaWeatherClient client = new KmaWeatherClient(new CampusProperties(null, null, null),
            JsonMapper.builder().build(), Clock.systemUTC());

    static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    /** 실제 응답 모양(response.header/body.items.item[])을 따른 가짜 응답 */
    static String body(List<String[]> rows) {
        List<String> items = new ArrayList<>();
        for (String[] r : rows) {
            items.add("{\"baseDate\":\"20261116\",\"baseTime\":\"0200\",\"category\":\"%s\",\"fcstDate\":\"%s\",\"fcstTime\":\"%s\",\"fcstValue\":\"%s\",\"nx\":60,\"ny\":74}"
                    .formatted(r[0], r[1], r[2], r[3]));
        }
        return "{\"response\":{\"header\":{\"resultCode\":\"00\",\"resultMsg\":\"NORMAL_SERVICE\"},"
                + "\"body\":{\"dataType\":\"JSON\",\"items\":{\"item\":[" + String.join(",", items) + "]},\"totalCount\":" + rows.size() + "}}}";
    }

    @Test
    @DisplayName("조선대 좌표는 기상청 격자 (60, 74)로 바뀐다")
    void grid() {
        // given / when / then: 기상청 격자 표의 광주 동구와 같은 칸
        assertThat(KmaWeatherClient.grid(35.1408, 126.9300)).containsExactly(60, 74);
    }

    @Test
    @DisplayName("오늘은 TMN·TMX·가장 높은 비 확률·낮 시간 비, 내일은 맑음, 지금 기온은 지금 시각 예보값")
    void parsesTodayAndTomorrow() {
        // given: 오늘 14시에 본 02시 발표. 오늘 15시에 비, 내일은 맑음
        String today = "20261116";
        String tomorrow = "20261117";
        String body = body(List.of(
                new String[] {"TMN", today, "0600", "4.0"}, new String[] {"TMX", today, "1500", "13.0"},
                new String[] {"TMP", today, "1400", "11"}, new String[] {"SKY", today, "1400", "4"},
                new String[] {"PTY", today, "1400", "0"}, new String[] {"POP", today, "1400", "30"},
                new String[] {"TMP", today, "1500", "12"}, new String[] {"SKY", today, "1500", "4"},
                new String[] {"PTY", today, "1500", "1"}, new String[] {"POP", today, "1500", "70"},
                new String[] {"TMN", tomorrow, "0600", "2.0"}, new String[] {"TMX", tomorrow, "1500", "15.0"},
                new String[] {"SKY", tomorrow, "0900", "1"}, new String[] {"PTY", tomorrow, "0900", "0"},
                new String[] {"POP", tomorrow, "0900", "10"}));

        // when
        Forecast f = client.parse(body, LocalDateTime.of(TODAY, java.time.LocalTime.of(14, 20))).orElseThrow();

        // then
        assertThat(f.nowTemperature()).isEqualTo(11.0);
        assertThat(f.nowCode()).isEqualTo(3); // 흐림
        assertThat(f.days()).extracting("date", "code", "minTemperature", "maxTemperature", "rainChance").containsExactly(
                org.assertj.core.groups.Tuple.tuple(TODAY, 61, 4.0, 13.0, 70),
                org.assertj.core.groups.Tuple.tuple(TODAY.plusDays(1), 0, 2.0, 15.0, 10));
    }

    @Test
    @DisplayName("지금 시각 칸이 없으면(02시대, 02시 발표는 03시부터) 기온은 가까운 칸으로, 날씨 코드는 모름(null)")
    void noExactHourNoNowCode() {
        // given: 오늘 02:20, 03시 칸에만 비
        String today = "20261116";
        String body = body(List.of(
                new String[] {"TMP", today, "0300", "5"}, new String[] {"SKY", today, "0300", "4"},
                new String[] {"PTY", today, "0300", "1"}, new String[] {"POP", today, "0300", "80"}));

        // when
        Forecast f = client.parse(body, LocalDateTime.of(TODAY, java.time.LocalTime.of(2, 20))).orElseThrow();

        // then: "지금 비가 와요"라고 하지 않게 nowCode는 비운다
        assertThat(f.nowTemperature()).isEqualTo(5.0);
        assertThat(f.nowCode()).isNull();
    }

    @Test
    @DisplayName("TMN·TMX가 없는 날은 시각별 기온에서 최저·최고를 고르고, 낮에 눈이 있으면 눈")
    void fallbackMinMaxAndSnow() {
        // given
        String d = "20261116";
        String body = body(List.of(
                new String[] {"TMP", d, "0900", "-1"}, new String[] {"PTY", d, "0900", "3"},
                new String[] {"TMP", d, "1300", "3"}, new String[] {"PTY", d, "1300", "0"}, new String[] {"SKY", d, "1300", "1"}));

        // when
        Forecast f = client.parse(body, LocalDateTime.of(TODAY, java.time.LocalTime.of(8, 0))).orElseThrow();

        // then: 8시엔 칸이 없어 다음 칸(9시) 값을 지금 값으로
        assertThat(f.days().getFirst()).extracting("code", "minTemperature", "maxTemperature").containsExactly(71, -1.0, 3.0);
        assertThat(f.nowTemperature()).isEqualTo(-1.0);
    }

    @Test
    @DisplayName("키 미등록 같은 오류 응답, XML 오류, 빈 목록은 지어내지 않고 실패로 본다")
    void errors() {
        // given / when / then
        LocalDateTime now = LocalDateTime.of(TODAY, java.time.LocalTime.NOON);
        assertThat(client.parse("{\"response\":{\"header\":{\"resultCode\":\"30\",\"resultMsg\":\"SERVICE_KEY_IS_NOT_REGISTERED_ERROR\"}}}", now)).isEmpty();
        assertThat(client.parse("<OpenAPI_ServiceResponse><cmmMsgHeader><returnReasonCode>30</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>", now)).isEmpty();
        assertThat(client.parse(body(List.of()), now)).isEmpty();
        assertThat(client.parse(null, now)).isEmpty();
    }

    @Test
    @DisplayName("예보 서버 고르기: auto는 키가 있으면 기상청, 없으면 Open-Meteo. 직접 정하면 그대로")
    void resolveProvider() {
        // given / when / then
        assertThat(CampusProperties.Weather.resolve("auto", "abc")).isEqualTo("kma");
        assertThat(CampusProperties.Weather.resolve(null, "")).isEqualTo("open-meteo");
        assertThat(CampusProperties.Weather.resolve("open-meteo", "abc")).isEqualTo("open-meteo");
        assertThat(CampusProperties.Weather.resolve("KMA", "")).isEqualTo("kma");
    }

    @Test
    @DisplayName("기상청 키가 있으면 주소는 https여야 한다 (로컬 가짜 서버만 http 허용)")
    void httpsOnlyWithKey() {
        // given / when / then
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new CampusProperties.Weather(true, "kma", "k", "http://evil.example.com",
                null, 0, 0, null, null, 0, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new CampusProperties.Weather(true, "kma", "k", "http://127.0.0.1:9", null, 0, 0, null, null, 0, null)
                .kmaBaseUrl()).isEqualTo("http://127.0.0.1:9");
    }
}
