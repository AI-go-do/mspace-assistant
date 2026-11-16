package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * 교내 셔틀 다음 출발. 시간표(설정값)만 보고, 실시간 위치는 모른다 (11차 회의: "실시간 아님"을 밝힌다).
 * 시간표가 없으면 시각을 지어내지 않고 NO_TIMETABLE로 답한다.
 */
@Service
public class CampusShuttle {

    static final int NEXT_COUNT = 3;
    static final String NO_TIMETABLE_NOTE = "교내 셔틀 시간표가 아직 등록되지 않았어요. 학교 안내를 확인해 주세요.";
    static final String NO_SERVICE_NOTE = "이 날은 등록된 셔틀 운행이 없어요.";
    static final String NONE_LEFT_NOTE = "이 시각 뒤로는 남은 셔틀이 없어요.";
    static final String HOLIDAY_NOTE = "공휴일이라 교내 셔틀이 운행하지 않아요.";
    /** 수시 운행(5~10분 간격)을 다른 노선의 정해진 출발과 견줄 때 쓰는 기다림. 공지의 간격 중 짧은 쪽 */
    static final Duration FREQUENT_WAIT = Duration.ofMinutes(5);

    private final CampusProperties props;
    private final Clock clock;

    public CampusShuttle(CampusProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
    }

    /**
     * @param date  null이면 오늘
     * @param after null이면 오늘은 지금, 다른 날은 하루 처음부터
     */
    public ShuttleTimes next(LocalDate date, LocalTime after) {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(kr.ac.chosun.mspace.assistant.mcp.common.SeoulTime.ZONE));
        LocalDate day = date == null ? now.toLocalDate() : date;
        // 오늘 기본값은 초까지 그대로 비교한다: 12:10:45에 12:10 차를 "다음 차"로 안내하지 않게 (HH:mm은 응답에서만)
        LocalTime from = startFrom(after, day, now);
        String dayName = day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.KOREAN);
        CampusProperties.Shuttle shuttle = props.shuttle();
        if (shuttle.routes().isEmpty()) {
            return new ShuttleTimes(day, dayName, hhmm(from), "NO_TIMETABLE", List.of(), shuttle.basis(), NO_TIMETABLE_NOTE);
        }
        if (shuttle.holiday(day)) {
            return new ShuttleTimes(day, dayName, hhmm(from), "HOLIDAY", List.of(), shuttle.basis(), HOLIDAY_NOTE);
        }
        List<ShuttleTimes.RouteTimes> routes = runningOn(day).stream().map(r -> routeTimes(r, from)).toList();
        String note = note(routes);
        return new ShuttleTimes(day, dayName, hhmm(from), null, routes, shuttle.basis(), note);
    }

    /** 그날 운행하는 노선 (계절·요일이 맞고 시간표가 있는 것). 공휴일이면 없음 */
    private List<CampusProperties.Route> runningOn(LocalDate day) {
        CampusProperties.Shuttle shuttle = props.shuttle();
        if (shuttle.holiday(day)) {
            return List.of();
        }
        return shuttle.routes().stream()
                .filter(r -> r.runs(shuttle.season()) && r.days().contains(day.getDayOfWeek())
                        && (!r.departures().isEmpty() || !r.windows().isEmpty()))
                .toList();
    }

    /**
     * at 뒤 가장 먼저 오는 셔틀 하나 (나갈 때 안내). 노선마다 정해진 다음 출발과 "수시 운행" 중 빠른 쪽을 견주고,
     * 수시 운행은 {@link #FREQUENT_WAIT}만큼 기다린다고 본다. 같으면 설정 순서(본관 먼저). 그날 남은 차가 없으면 empty.
     * 초까지 비교한다: 17:00:30에는 17:00 차를 안내하지 않는다
     */
    public Optional<NextShuttle> nextAt(LocalDateTime at) {
        LocalTime t = at.toLocalTime();
        NextShuttle best = null;
        Duration bestWait = null;
        for (CampusProperties.Route r : runningOn(at.toLocalDate())) {
            Optional<LocalTime> dep = r.departures().stream().filter(d -> !d.isBefore(t)).findFirst();
            CampusProperties.Window running = r.runningAt(t);
            boolean frequent = running != null && running.frequent();
            Duration fixedWait = dep.map(d -> Duration.between(t, d)).orElse(null);
            Duration wait;
            NextShuttle candidate;
            // 아직 시작 전인 수시 운행(07:39에 본 07:40~17:00)은 시작까지 기다림 + 수시 기다림으로 견준다
            CampusProperties.Window upcoming = running == null ? r.windows().stream()
                    .filter(w -> w.frequent() && w.from().isAfter(t)).findFirst().orElse(null) : null;
            Duration upcomingWait = upcoming == null ? null : Duration.between(t, upcoming.from());
            if (frequent && (fixedWait == null || FREQUENT_WAIT.compareTo(fixedWait) < 0)) {
                wait = FREQUENT_WAIT;
                candidate = new NextShuttle(shortName(r.name()), null, null, NextShuttle.FREQUENT_NOTE);
            } else if (upcomingWait != null && (fixedWait == null || upcomingWait.compareTo(fixedWait) < 0)) {
                wait = upcomingWait;
                candidate = new NextShuttle(shortName(r.name()), hhmm(upcoming.from()), (int) upcomingWait.toMinutes(),
                        NextShuttle.FREQUENT_NOTE);
            } else if (fixedWait != null) {
                wait = fixedWait;
                candidate = new NextShuttle(shortName(r.name()), hhmm(dep.get()), (int) fixedWait.toMinutes(), null);
            } else {
                continue;
            }
            if (bestWait == null || wait.compareTo(bestWait) < 0) {
                best = candidate;
                bestWait = wait;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * deadline까지 타야 하는 가장 늦은 셔틀 (아침 안내: "9시 수업이면 늦어도 08:40"). deadline에 수시 운행 중인 노선이 있으면
     * 그 노선(시각 없음). 아니면 now~deadline 사이 정해진 출발 중 가장 늦은 것. inMinutes는 now부터. 없으면 empty
     */
    public Optional<NextShuttle> latestBy(LocalDateTime deadline, LocalDateTime now) {
        if (deadline.isBefore(now)) {
            return Optional.empty();
        }
        LocalTime d = deadline.toLocalTime();
        LocalTime from = deadline.toLocalDate().equals(now.toLocalDate()) ? now.toLocalTime() : LocalTime.MIN;
        NextShuttle best = null;
        LocalTime bestAt = null;
        for (CampusProperties.Route r : runningOn(deadline.toLocalDate())) {
            CampusProperties.Window running = r.runningAt(d);
            if (running != null && running.frequent()) {
                return Optional.of(new NextShuttle(shortName(r.name()), null, null, NextShuttle.FREQUENT_NOTE));
            }
            Optional<LocalTime> last = r.departures().stream().filter(x -> !x.isBefore(from) && !x.isAfter(d))
                    .reduce((a, b) -> b);
            if (last.isPresent() && (bestAt == null || last.get().isAfter(bestAt))) {
                bestAt = last.get();
                int minutes = (int) Duration.between(now, deadline.toLocalDate().atTime(bestAt)).toMinutes();
                best = new NextShuttle(shortName(r.name()), hhmm(bestAt), minutes, null);
            }
        }
        return Optional.ofNullable(best);
    }

    /** "본관 순환 버스" → "본관 순환" (문장에 "셔틀"을 붙여 쓴다) */
    static String shortName(String name) {
        String n = name == null ? "" : name.strip();
        return n.endsWith(" 버스") ? n.substring(0, n.length() - 3) : n;
    }

    private static LocalTime startFrom(LocalTime after, LocalDate day, ZonedDateTime now) {
        if (after != null) {
            return after;
        }
        return day.equals(now.toLocalDate()) ? now.toLocalTime() : LocalTime.MIN;
    }

    private static ShuttleTimes.RouteTimes routeTimes(CampusProperties.Route r, LocalTime from) {
        CampusProperties.Window running = r.runningAt(from);
        List<LocalTime> next = r.departures().stream().filter(t -> !t.isBefore(from)).limit(NEXT_COUNT).toList();
        CampusProperties.Window upcoming = running == null ? r.upcomingAfter(from) : null;
        if (upcoming != null && !next.isEmpty() && !upcoming.from().isBefore(next.getFirst())) {
            upcoming = null; // 정해진 출발이 먼저면 그걸로 충분하다
        }
        return new ShuttleTimes.RouteTimes(r.name(), r.stop(), next.stream().map(CampusShuttle::hhmm).toList(),
                r.departures().isEmpty() ? null : hhmm(r.departures().getLast()),
                running == null ? null : running.text(), upcoming == null ? null : upcoming.text());
    }

    private static String note(List<ShuttleTimes.RouteTimes> routes) {
        if (routes.isEmpty()) {
            return NO_SERVICE_NOTE;
        }
        boolean noneLeft = routes.stream().allMatch(r -> r.next().isEmpty() && r.running() == null && r.upcoming() == null);
        return noneLeft ? NONE_LEFT_NOTE : null;
    }

    private static String hhmm(LocalTime t) {
        return "%02d:%02d".formatted(t.getHour(), t.getMinute());
    }
}
