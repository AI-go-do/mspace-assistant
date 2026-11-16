package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.LeaveBrief.Mode;
import kr.ac.chosun.mspace.assistant.mcp.common.SeoulTime;
import kr.ac.chosun.mspace.assistant.mcp.common.UserCredential;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.DaySchedule;
import kr.ac.chosun.mspace.assistant.mcp.schedule.application.MySchedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 나갈 때 안내: 셔틀(메모리 시간표) · 시내버스(광주 BIS) · 날씨(기상청)를 모아 고정 문장에 끼운다. 모델 호출 0번.
 * <ul>
 *   <li>시내버스·날씨는 동시에 부르고 둘 다 합쳐 {@link LeaveBriefProperties#timeout()}(2초)까지만 기다린다.
 *       늦거나 실패한 항목만 null로 두고 나머지로 문장을 만든다</li>
 *   <li>캐시와 "만료 순간 한 번만 부르기"는 각 클라이언트(GwangjuBusClient 30초, KmaWeatherClient 10분)가 이미 한다.
 *       여기서는 기다림을 끊기만 하고 진행 중인 호출은 끊지 않는다(끊으면 실패가 캐시에 남아 30초 동안 버스가 비어 보인다)</li>
 *   <li>DB 쓰기가 없어 트랜잭션 대상이 아니다. 학생 정보는 시간표(첫·마지막 수업 시각)만 쓰고 외부로 보내지 않는다</li>
 * </ul>
 */
@Service
public class LeaveBriefService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LeaveBriefService.class);

    static final String SHUTTLE_IN = "%s 셔틀은 %d분 뒤(%s)에 와요.";
    static final String SHUTTLE_NOW = "%s 셔틀이 지금(%s) 출발해요.";
    static final String SHUTTLE_FREQUENT = "%s 셔틀은 " + NextShuttle.FREQUENT_NOTE + ".";
    static final String SHUTTLE_FREQUENT_FROM = "%s 셔틀은 %s부터 " + NextShuttle.FREQUENT_NOTE + ".";
    static final String MORNING_FIXED = "%s 첫 수업이면 늦어도 %s %s 셔틀을 타세요.";
    static final String MORNING_FREQUENT = "%s 첫 수업이면 %s 셔틀이 5~10분 간격으로 다니니 %s 전에 타세요.";
    static final String LAST_CLASS = "마지막 수업이 %s에 끝나요.";
    static final String NO_CLASS = "이 날은 입력한 수업이 없어요.";
    static final String SCHEDULE_FAILED = "시간표를 불러오지 못했어요.";
    static final String BUS = "%s 정류장에 %s 도착해요.";
    static final String RAIN_NOW = "지금 비가 오고 있어요. 우산 꼭 챙기세요.";
    static final String SNOW_NOW = "지금 눈이 오고 있어요. 길이 미끄러우니 조심하세요.";
    static final String RAIN_LATER = "비 소식이 있어요. 우산 챙기세요.";
    static final String SNOW_LATER = "눈 소식이 있어요. 길이 미끄러우니 조심하세요.";
    static final String RAIN_CHANCE = "비 올 확률이 %d%%예요. 우산을 챙기면 좋아요.";
    static final String NOTHING = "지금 안내할 셔틀·버스·날씨 정보가 없어요.";
    /** 문장에 넣는 시내버스 수. 목록(cityBus)에는 다 준다 */
    static final int BUS_IN_MESSAGE = 2;

    private final CampusShuttle shuttle;
    private final CityBus bus;
    private final WeatherPort weather;
    private final CampusProperties campus;
    private final LeaveBriefProperties props;
    private final MySchedule schedule;
    private final Clock clock;
    private final ExecutorService pool;

    @Autowired
    public LeaveBriefService(CampusShuttle shuttle, CityBus bus, WeatherPort weather, CampusProperties campus,
                             LeaveBriefProperties props, MySchedule schedule, Clock clock) {
        this(shuttle, bus, weather, campus, props, schedule, clock, newPool(props.threads()));
    }

    LeaveBriefService(CampusShuttle shuttle, CityBus bus, WeatherPort weather, CampusProperties campus,
                      LeaveBriefProperties props, MySchedule schedule, Clock clock, ExecutorService pool) {
        this.shuttle = shuttle;
        this.bus = bus;
        this.weather = weather;
        this.campus = campus;
        this.props = props;
        this.schedule = schedule;
        this.clock = clock;
        this.pool = pool;
    }

    /**
     * 플랫폼 스레드 풀(최대 threads, 대기 2배). 가상 스레드를 쓰지 않는 이유: 버스 클라이언트가 synchronized 안에서
     * HTTP를 기다려 Java 21에서는 가상 스레드가 캐리어 스레드를 붙잡는다(pinning). 줄이 차면 거절 → 그 항목만 null
     */
    private static ExecutorService newPool(int threads) {
        AtomicInteger n = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(threads * 2), r -> {
            Thread t = new Thread(r, "leave-brief-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public void destroy() {
        pool.shutdownNow();
    }

    /**
     * @param at   기준 시각. null이면 지금
     * @param mode null이면 LEAVE
     * @param stop 시내버스 타는 곳(학생 말 그대로, 예: "공대 앞"). null이면 설정 목록의 첫 정류장(해오름관)
     */
    public LeaveBrief brief(UserCredential credential, OffsetDateTime at, Mode mode, String stop) {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(SeoulTime.ZONE));
        ZonedDateTime base = at == null ? now : at.atZoneSameInstant(SeoulTime.ZONE);
        Mode m = mode == null ? Mode.LEAVE : mode;
        List<String> parts = new ArrayList<>();
        String classAt = null;
        NextShuttle next;
        String shuttleSentence;
        if (m == Mode.LEAVE) {
            next = shuttle.nextAt(base.toLocalDateTime()).orElse(null);
            shuttleSentence = leaveSentence(next);
        } else {
            DaySchedule day = day(credential, base);
            Optional<OffsetDateTime> classTime = day == null ? Optional.empty() : classTime(day, m);
            if (day == null) {
                parts.add(SCHEDULE_FAILED);
            } else if (classTime.isEmpty()) {
                parts.add(NO_CLASS);
            }
            if (m == Mode.MORNING && classTime.isPresent()) {
                ZonedDateTime start = classTime.get().atZoneSameInstant(SeoulTime.ZONE);
                ZonedDateTime deadline = start.minus(props.arriveMargin());
                classAt = hhmm(start);
                next = shuttle.latestBy(deadline.toLocalDateTime(), base.toLocalDateTime()).orElse(null);
                shuttleSentence = morningSentence(next, classAt, hhmm(deadline));
            } else {
                if (m == Mode.LAST_CLASS && classTime.isPresent()) {
                    ZonedDateTime end = classTime.get().atZoneSameInstant(SeoulTime.ZONE);
                    classAt = hhmm(end);
                    parts.add(LAST_CLASS.formatted(classAt));
                    base = end.isAfter(base) ? end : base; // 이미 끝났으면 지금 나가는 것으로 본다
                }
                // 아침인데 수업을 모르면 "늦어도 몇 시"를 정할 기준이 없다 → 셔틀은 비운다
                next = m == Mode.MORNING ? null : shuttle.nextAt(base.toLocalDateTime()).orElse(null);
                shuttleSentence = leaveSentence(next);
            }
        }
        ZonedDateTime when = base;
        boolean realtime = Duration.between(now, when).abs().compareTo(props.realtimeWindow()) <= 0;

        long deadline = System.nanoTime() + props.timeout().toNanos();
        String said = stop == null || stop.isBlank() ? defaultStop() : stop;
        Future<Optional<BusArrivals>> busCall = realtime && campus.cityBus().connected() && said != null
                ? submit("citybus", () -> Optional.of(bus.now(said))) : CompletableFuture.completedFuture(Optional.empty());
        Future<Optional<Forecast>> weatherCall = campus.weather().enabled()
                ? submit("weather", weather::forecast) : CompletableFuture.completedFuture(Optional.empty());
        // 정류장을 못 골랐거나(UNKNOWN_STOP) 모든 방향이 실패하면 null. 방향 둘의 버스는 남은 분 순으로 합친다
        Optional<BusArrivals> arrivals = await("citybus", busCall, deadline).filter(a -> a.code() == null);
        String busStop = arrivals.map(BusArrivals::stop).orElse(null);
        List<LeaveBrief.Bus> buses = arrivals.map(LeaveBriefService::flatten).orElse(null);
        Optional<Forecast> forecast = await("weather", weatherCall, deadline);
        // "지금 비가 와요"는 지금 시각 예보 칸이 있을 때만. 없으면 그날 대표 날씨라 "비 소식이 있어요"로 말한다
        boolean nowKnown = realtime && forecast.map(f -> f.nowCode() != null).orElse(false);
        LeaveBrief.Weather w = forecast.flatMap(f -> weather(f, when, nowKnown)).orElse(null);

        if (shuttleSentence != null) {
            parts.add(shuttleSentence);
        }
        busSentence(busStop, buses).ifPresent(parts::add);
        weatherSentence(w, nowKnown).ifPresent(parts::add);
        String message = parts.isEmpty() ? NOTHING : String.join(" ", parts);
        return new LeaveBrief(m.name(), when.toOffsetDateTime().withNano(0), classAt, next, busStop, buses, w, message);
    }

    private DaySchedule day(UserCredential credential, ZonedDateTime base) {
        try {
            return schedule.of(credential, base.toLocalDate());
        } catch (RuntimeException e) { // Redis 장애 등. 시간표 없이도 셔틀·버스·날씨는 준다
            log.warn("leave-brief schedule ok=false cause={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static Optional<OffsetDateTime> classTime(DaySchedule day, Mode m) {
        if (m == Mode.LAST_CLASS) {
            return Optional.ofNullable(day.lastClassEndAt());
        }
        return day.classes().stream().map(DaySchedule.ClassOfDay::startAt).min(OffsetDateTime::compareTo);
    }

    private <T> Future<Optional<T>> submit(String name, Callable<Optional<T>> call) {
        try {
            return pool.submit(call);
        } catch (RejectedExecutionException e) {
            log.warn("leave-brief {} ok=false cause=busy", name);
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }

    private static <T> Optional<T> await(String name, Future<Optional<T>> f, long deadline) {
        try {
            return f.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            log.warn("leave-brief {} ok=false cause=timeout", name);
            f.cancel(false); // 진행 중인 호출은 끝까지 두어 캐시를 채우게 한다
            return Optional.empty();
        } catch (ExecutionException e) {
            log.warn("leave-brief {} ok=false cause={}", name, e.getCause() == null ? "?" : e.getCause().getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** 기준 날짜의 예보. 지금이면 그 시각 칸의 날씨, 아니면 그날 낮 대표 날씨로 강수를 정한다 */
    private static Optional<LeaveBrief.Weather> weather(Forecast f, ZonedDateTime base, boolean nowKnown) {
        return f.days().stream().filter(d -> base.toLocalDate().equals(d.date())).findFirst().map(d -> {
            Integer code = nowKnown ? f.nowCode() : d.code();
            return new LeaveBrief.Weather(precip(code), d.rainChance());
        });
    }

    /** WMO 코드 → RAIN · SNOW · NONE (이슬비·소나기·뇌우는 비) */
    static String precip(Integer code) {
        if (code == null) {
            return "NONE";
        }
        if (code >= 71 && code <= 77 || code == 85 || code == 86) {
            return "SNOW";
        }
        boolean rain = code >= 51 && code <= 67 || code >= 80 && code <= 82 || code >= 95 && code <= 99;
        return rain ? "RAIN" : "NONE";
    }

    static String leaveSentence(NextShuttle s) {
        if (s == null) {
            return null;
        }
        if (s.nextAt() == null) {
            return SHUTTLE_FREQUENT.formatted(s.route());
        }
        if (s.note() != null) {
            return SHUTTLE_FREQUENT_FROM.formatted(s.route(), s.nextAt());
        }
        return s.inMinutes() <= 0 ? SHUTTLE_NOW.formatted(s.route(), s.nextAt())
                : SHUTTLE_IN.formatted(s.route(), s.inMinutes(), s.nextAt());
    }

    static String morningSentence(NextShuttle s, String classAt, String deadline) {
        if (s == null) {
            return null;
        }
        return s.nextAt() == null ? MORNING_FREQUENT.formatted(classAt, s.route(), deadline)
                : MORNING_FIXED.formatted(classAt, s.nextAt(), s.route());
    }

    private String defaultStop() {
        List<String> names = campus.cityBus().stopNames();
        return names.isEmpty() ? null : names.getFirst();
    }

    private static List<LeaveBrief.Bus> flatten(BusArrivals a) {
        return a.directions().stream()
                .flatMap(d -> d.buses().stream().map(b -> new LeaveBrief.Bus(b.line(), b.minutes(), d.toward())))
                .sorted(java.util.Comparator.comparing(LeaveBrief.Bus::inMinutes,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
    }

    /** "조선대해오름관 정류장에 급행03번이 4분 뒤, 27번이 곧 도착해요." 남은 분을 모르는 버스는 문장에서 뺀다 */
    static Optional<String> busSentence(String stop, List<LeaveBrief.Bus> buses) {
        if (buses == null) {
            return Optional.empty();
        }
        List<String> items = buses.stream().filter(b -> b.inMinutes() != null && b.routeName() != null)
                .limit(BUS_IN_MESSAGE)
                .map(b -> line(b.routeName()) + "이 " + (b.inMinutes() <= 0 ? "곧" : b.inMinutes() + "분 뒤"))
                .toList();
        return items.isEmpty() ? Optional.empty() : Optional.of(BUS.formatted(stop, String.join(", ", items)));
    }

    private static String line(String name) {
        String n = name.strip();
        return n.endsWith("번") ? n : n + "번";
    }

    /** 맑거나 비 올 확률이 기준보다 낮으면 문장을 넣지 않는다 */
    Optional<String> weatherSentence(LeaveBrief.Weather w, boolean now) {
        if (w == null) {
            return Optional.empty();
        }
        return switch (w.precip()) {
            case "RAIN" -> Optional.of(now ? RAIN_NOW : RAIN_LATER);
            case "SNOW" -> Optional.of(now ? SNOW_NOW : SNOW_LATER);
            default -> w.pop() != null && w.pop() >= campus.weather().umbrellaPercent()
                    ? Optional.of(RAIN_CHANCE.formatted(w.pop())) : Optional.empty();
        };
    }

    private static String hhmm(ZonedDateTime t) {
        return "%02d:%02d".formatted(t.getHour(), t.getMinute());
    }
}
