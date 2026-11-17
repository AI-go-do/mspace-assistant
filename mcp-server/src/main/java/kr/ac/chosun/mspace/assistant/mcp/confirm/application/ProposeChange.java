package kr.ac.chosun.mspace.assistant.mcp.confirm.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import kr.ac.chosun.mspace.assistant.mcp.common.CoreApiException;
import kr.ac.chosun.mspace.assistant.mcp.common.SeoulTime;
import kr.ac.chosun.mspace.assistant.mcp.common.UserCredential;
import kr.ac.chosun.mspace.assistant.mcp.reservation.application.MyReservation;
import kr.ac.chosun.mspace.assistant.mcp.reservation.application.ReservationQueryPort;
import kr.ac.chosun.mspace.assistant.mcp.reservation.application.ReservationStatus;
import kr.ac.chosun.mspace.assistant.mcp.room.application.RoomAvailabilityPort;
import kr.ac.chosun.mspace.assistant.mcp.room.application.RoomStatusPort;
import org.springframework.stereotype.Service;

/** 쓰기 도구 1단계: 확인안 문장과 확인 토큰을 만든다. 쓰기 API는 부르지 않는다(취소·퇴실은 내 예약 조회만) */
@Service
public class ProposeChange {

    static final String MIDNIGHT_NOTE = "자정 이후 부분은 예약할 때 확인돼요.";

    private final ConfirmationStore store;
    private final ReservationQueryPort reservations;
    private final Clock clock;
    private final ContinueProperties continuation;
    private final RoomAvailabilityPort roomDays;
    private final RoomStatusPort roomsNow;

    public ProposeChange(ConfirmationStore store, ReservationQueryPort reservations, Clock clock,
                         ContinueProperties continuation, RoomAvailabilityPort roomDays, RoomStatusPort roomsNow) {
        this.store = store;
        this.reservations = reservations;
        this.clock = clock;
        this.continuation = continuation;
        this.roomDays = roomDays;
        this.roomsNow = roomsNow;
    }

    /**
     * 취소 확인안. 내용은 내 예약 목록에서 채운다. 안 될 게 뻔한 경우(대표자 아님, 이미 시작)는 여기서 먼저 알려 주지만,
     * 최종 판단은 실행할 때 core가 한다 (그 사이 상태가 바뀔 수 있음).
     */
    public Proposal cancel(UserCredential credential, long reservationId) {
        MyReservation r = mine(credential, reservationId);
        requireOwner(r, "취소");
        if (r.status() != ReservationStatus.BOOKED) {
            throw new CoreApiException("RESERVATION_NOT_CANCELABLE",
                    r.status() == ReservationStatus.IN_USE ? "사용 중인 예약은 취소할 수 없어요. 퇴실을 해 주세요."
                            : "이미 끝났거나 취소된 예약이에요.", 409);
        }
        // BOOKED여도 시작 시각이 지났으면(노쇼 판정 전 15분) core가 409로 막는다. 확인을 누른 뒤 실패하지 않게 먼저 거른다
        if (r.startAt() != null && !clock.instant().isBefore(r.startAt().toInstant())) {
            throw new CoreApiException("RESERVATION_NOT_CANCELABLE",
                    "이미 시작 시각이 지난 예약은 취소할 수 없어요. 쓰지 않으면 노쇼로 처리돼요.", 409);
        }
        String summary = "%s 예약을 취소할까요?".formatted(describe(r));
        var issued = store.issue(credential, new PendingAction.Cancel(reservationId));
        return new Proposal(issued.token(), seoul(issued.expiresAt()), summary, List.of(), 0);
    }

    /** 퇴실 확인안. 끝나기 전이면 조기 퇴실이라고 알린다 (FR-RSV-008) */
    public Proposal checkout(UserCredential credential, long reservationId) {
        MyReservation r = mine(credential, reservationId);
        requireOwner(r, "퇴실");
        if (r.status() != ReservationStatus.IN_USE) {
            throw new CoreApiException("RESERVATION_NOT_IN_USE",
                    r.status() == ReservationStatus.BOOKED ? "아직 입실하지 않은 예약이에요. 쓰지 않을 거면 취소해 주세요."
                            : "이미 끝난 예약이에요.", 409);
        }
        List<String> notes = new ArrayList<>();
        if (r.endAt() != null && clock.instant().isBefore(r.endAt().toInstant())) {
            notes.add("끝나는 시각(" + r.endAt().toLocalTime() + ") 전이라 조기 퇴실이에요. 퇴실하면 방이 바로 비어요.");
        }
        String summary = "%s 사용을 끝내고 퇴실할까요?".formatted(describe(r));
        var issued = store.issue(credential, new PendingAction.Checkout(reservationId));
        return new Proposal(issued.token(), seoul(issued.expiresAt()), summary, notes, 0);
    }

    /**
     * 연장 확인안 (FR-RSV-105). 끝 시각을 minutes만큼 늘린다. 대표자·사용 중·종료 직전·30분 단위는 여기서 먼저 거르고,
     * 1회 제한과 다음 칸이 비었는지는 core가 실행할 때 본다(409면 지금 예약은 그대로 남는다).
     */
    public Proposal continueUse(UserCredential credential, long reservationId, int minutes) {
        MyReservation r = mine(credential, reservationId);
        requireOwner(r, "연장");
        if (r.status() != ReservationStatus.IN_USE) {
            throw new CoreApiException("RESERVATION_NOT_IN_USE",
                    r.status() == ReservationStatus.BOOKED ? "입실한 뒤에 연장할 수 있어요."
                            : "이미 끝난 예약이에요.", 409);
        }
        if (minutes <= 0 || minutes > continuation.maxMinutes() || minutes % continuation.slotMinutes() != 0) {
            throw new CoreApiException("RESERVATION_INVALID_LENGTH",
                    "연장은 %d분 단위로 최대 %d분까지 할 수 있어요.".formatted(
                            continuation.slotMinutes(), continuation.maxMinutes()), 400);
        }
        java.time.Instant now = clock.instant();
        java.time.Instant end = r.endAt().toInstant();
        if (now.isBefore(end.minus(java.time.Duration.ofMinutes(continuation.openBeforeMinutes())))
                || !now.isBefore(end)) {
            throw new CoreApiException("RESERVATION_EXTENSION_NOT_OPEN",
                    "연장은 끝나기 %d분 전부터 끝나기 전까지만 할 수 있어요. (지금 끝 시각 %s)".formatted(
                            continuation.openBeforeMinutes(), r.endAt().toLocalTime()), 409);
        }
        OffsetDateTime newEnd = SeoulTime.of(r.endAt().plusMinutes(minutes));
        List<String> notes = List.of(
                "연장은 한 번만 할 수 있어요.",
                "연장하면 입실 번호가 새로 나와요. 다시 들어갈 때는 새 번호를 써요.",
                "다음 시간에 다른 예약이 있으면 연장되지 않고 지금 예약이 그대로 남아요.");
        String summary = "%s 사용을 %s까지 %d분 연장할까요?".formatted(describe(r), newEnd.toLocalTime(), minutes);
        var issued = store.issue(credential, new PendingAction.Continue(reservationId, newEnd));
        return new Proposal(issued.token(), seoul(issued.expiresAt()), summary, notes, 0);
    }

    private MyReservation mine(UserCredential credential, long reservationId) {
        MyReservation r = reservations.findMine(credential).stream().filter(m -> m.id() == reservationId).findFirst()
                .orElseThrow(() -> new CoreApiException("RESERVATION_NOT_FOUND",
                        "찾을 수 없는 예약이에요. 내 예약에서 다시 골라 주세요.", 404));
        // 시각·방 이름이 빠진 응답으로 확인안을 만들면 시작 시각 검사를 건너뛰거나 "null …" 문장이 나간다.
        if (r.startAt() == null || r.endAt() == null || r.roomName() == null) {
            throw new CoreApiException("CORE_ERROR", "예약 정보를 읽지 못했어요. 내 예약에서 확인해 주세요.", 502);
        }
        return r;
    }

    private static void requireOwner(MyReservation r, String verb) {
        if (!r.owner()) {
            throw new CoreApiException("NOT_RESERVATION_OWNER", "대표자만 " + verb + "할 수 있어요.", 403);
        }
    }

    /** 1번 방 11월 3일(화) 14:00–16:00 */
    private static String describe(MyReservation r) {
        return "%s %s %s–%s".formatted(r.roomName(), day(r.startAt()), r.startAt().toLocalTime(), r.endAt().toLocalTime());
    }

    private static OffsetDateTime seoul(java.time.Instant t) {
        return t.atZone(SeoulTime.ZONE).toOffsetDateTime();
    }

    /**
     * 예약 확인안. headcount가 null이면("아무렇게나"처럼 인원을 정하지 않음) 방 인원 범위를 core에서 읽어,
     * 확인 카드가 최소−1 ~ 최대−1명의 학번을 받게 한다(최소를 채워야 [확인]). 학번은 모델로 가지 않는다 (A-5)
     */
    public Proposal create(UserCredential credential, int roomId, OffsetDateTime startAt, OffsetDateTime endAt,
                           Integer headcount) {
        if ((headcount != null && headcount < 1) || !endAt.isAfter(startAt)) {
            throw new CoreApiException("INVALID_REQUEST", "인원은 1명 이상, 끝 시각은 시작보다 뒤여야 해요.");
        }
        OffsetDateTime start = SeoulTime.of(startAt);
        OffsetDateTime end = SeoulTime.of(endAt);
        List<String> notes = new ArrayList<>();
        boolean nextDay = end.toLocalDate().isAfter(start.toLocalDate())
                && !(end.toLocalDate().equals(start.toLocalDate().plusDays(1)) && end.toLocalTime().equals(java.time.LocalTime.MIDNIGHT));
        if (nextDay) {
            notes.add(MIDNIGHT_NOTE);
        }
        Others others = headcount != null ? Others.exactly(headcount)
                : roomDays.findDay(start.toLocalDate(), credential).rooms().stream()
                        .filter(r -> r.roomId() == roomId).findFirst()
                        .map(r -> Others.range(r.minPeople(), r.maxPeople()))
                        .orElseThrow(ProposeChange::roomNotFound);
        others.note().ifPresent(notes::add);
        String summary = "%d번 방, %s %s–%s, %s으로 예약할까요?".formatted(
                roomId, day(start), start.toLocalTime(), end.toLocalTime(), others.people());
        var issued = store.issue(credential, new PendingAction.Create(roomId, start, end, others.min(), others.max()));
        return others.proposal(issued.token(), seoul(issued.expiresAt()), summary, notes);
    }

    /**
     * 지금 바로 쓰기 확인안 (FR-RSV-103). 시작은 [확인]을 누른 시각(core가 정함), 끝은 30분 칸, 지금 + 최대 2시간을 칸으로 올린
     * 시각까지. 여기서 먼저 거르는 건 [확인] 뒤 실패를 줄이려는 것이고, 방이 지금 비었는지는 core가 실행할 때 본다(409면 안내).
     */
    public Proposal startNow(UserCredential credential, int roomId, OffsetDateTime endAt, Integer headcount) {
        if (headcount != null && headcount < 1) {
            throw new CoreApiException("INVALID_REQUEST", "인원은 1명 이상이어야 해요.");
        }
        OffsetDateTime now = clock.instant().atZone(SeoulTime.ZONE).toOffsetDateTime();
        OffsetDateTime end = SeoulTime.of(endAt);
        long slotSeconds = continuation.slotMinutes() * 60L;
        if (end.getNano() != 0 || end.toEpochSecond() % slotSeconds != 0) {
            throw new CoreApiException("RESERVATION_NOT_ON_SLOT", "끝 시각은 정각 또는 30분이어야 해요.", 400);
        }
        OffsetDateTime latest = ceilToSlot(now.plusMinutes(continuation.maxMinutes()), slotSeconds);
        if (!end.isAfter(now) || end.isAfter(latest)) {
            throw new CoreApiException("RESERVATION_INVALID_LENGTH",
                    "지금 바로 쓰기는 지금부터 %s까지 고를 수 있어요.".formatted(latest.toLocalTime()), 400);
        }
        List<String> notes = new ArrayList<>();
        notes.add("확인을 누른 시각부터 시작돼요. 10분 안에 문 앞 카메라에 QR을 비춰 입실하지 않으면 노쇼가 돼요.");
        Others others = headcount != null ? Others.exactly(headcount)
                : roomsNow.status(credential).rooms().stream()
                        .filter(r -> r.roomId() == roomId).findFirst()
                        .map(r -> Others.range(r.minPeople(), r.maxPeople()))
                        .orElseThrow(ProposeChange::roomNotFound);
        others.note().ifPresent(notes::add);
        String summary = "%d번 방을 지금부터 %s까지 %s으로 바로 쓸까요?".formatted(roomId, end.toLocalTime(), others.people());
        var issued = store.issue(credential, new PendingAction.StartNow(roomId, end, others.min(), others.max()));
        return others.proposal(issued.token(), seoul(issued.expiresAt()), summary, notes);
    }

    private static CoreApiException roomNotFound() {
        return new CoreApiException("ROOM_NOT_FOUND", "없는 방 번호예요. 빈방 찾기에서 다시 골라 주세요.", 404);
    }

    /**
     * 확인 카드에서 받을 참여자 수(대표자 빼고). 인원을 말했으면 min = max = 인원 − 1,
     * 말하지 않았으면 방 인원 범위 − 1 (예: 3~5명 방 → 2~4명)
     */
    record Others(int min, int max, boolean fixed) {

        static Others exactly(int headcount) {
            return new Others(headcount - 1, headcount - 1, true);
        }

        static Others range(int minPeople, int maxPeople) {
            return new Others(Math.max(0, minPeople - 1), Math.max(0, maxPeople - 1), false);
        }

        /** 확인안 문장의 인원 부분: "3명" 또는 "나 포함 3~5명" */
        String people() {
            return fixed ? (min + 1) + "명" : "나 포함 %d~%d명".formatted(min + 1, max + 1);
        }

        Optional<String> note() {
            if (fixed) {
                return min > 0 ? Optional.of("함께 쓰는 " + min + "명의 학번은 확인 화면에서 입력해요.") : Optional.empty();
            }
            return Optional.of("인원을 정하지 않아서 함께 쓰는 사람을 확인 화면에서 %d~%d명 넣어요. %d명을 넣으면 확인을 누를 수 있어요."
                    .formatted(min, max, min));
        }

        Proposal proposal(String token, OffsetDateTime expiresAt, String summary, List<String> notes) {
            return new Proposal(token, expiresAt, summary, notes, min, min, max);
        }
    }

    /** 14:17 → 14:30 (core ReservationTime.ceilToSlot과 같은 규칙) */
    static OffsetDateTime ceilToSlot(OffsetDateTime t, long slotSeconds) {
        long s = t.toEpochSecond();
        long rem = Math.floorMod(s, slotSeconds);
        OffsetDateTime floored = t.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(rem);
        return rem == 0 && t.getNano() == 0 ? floored : floored.plusSeconds(slotSeconds);
    }

    /** 11월 3일(화) */
    static String day(OffsetDateTime t) {
        return "%d월 %d일(%s)".formatted(t.getMonthValue(), t.getDayOfMonth(),
                t.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.KOREAN));
    }
}
