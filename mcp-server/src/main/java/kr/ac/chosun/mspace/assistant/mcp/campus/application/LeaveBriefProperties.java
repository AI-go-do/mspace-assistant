package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 나갈 때 안내 설정 (application.yml의 mspace.campus.leave-brief).
 *
 * @param timeout        시내버스·날씨 호출을 기다리는 시간. 넘으면 그 항목만 null로 두고 나머지로 문장을 만든다
 * @param realtimeWindow 기준 시각이 지금에서 이만큼 안이면 "지금"으로 본다. 시내버스 도착(실시간)은 이때만 넣는다
 * @param arriveMargin   아침 안내: 첫 수업 시작 이만큼 전까지 탈 셔틀을 고른다 (타는 시간 + 걷는 시간, 영준 11/16 확인)
 * @param threads        외부 호출용 스레드 최대 수. 다 차면 기다리지 않고 그 항목을 null로 둔다
 */
@ConfigurationProperties("mspace.campus.leave-brief")
public record LeaveBriefProperties(Duration timeout, Duration realtimeWindow, Duration arriveMargin, int threads) {

    public LeaveBriefProperties {
        timeout = timeout == null ? Duration.ofSeconds(2) : timeout;
        realtimeWindow = realtimeWindow == null ? Duration.ofMinutes(5) : realtimeWindow;
        arriveMargin = arriveMargin == null ? Duration.ofMinutes(15) : arriveMargin;
        threads = threads <= 0 ? 8 : threads;
    }
}
