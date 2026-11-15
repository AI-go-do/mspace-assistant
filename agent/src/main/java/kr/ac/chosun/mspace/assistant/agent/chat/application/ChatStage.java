package kr.ac.chosun.mspace.assistant.agent.chat.application;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 채팅이 지금 어느 단계인지 화면에 알려 주는 짧은 글 ("빈방을 찾는 중이에요").
 * <p>
 * 대화 한 번은 모델 호출 평균 2.4번 + 도구 호출이라 완성 답까지 몇 초가 걸린다(11/12 실측 중앙 4.6초).
 * 그동안 "생각하는 중"만 보이면 멈춘 것처럼 보여서, 폴링 응답(PENDING)에 단계를 실어 1~2초 안에 무엇을 하는지 보이게 한다.
 * <p>
 * 작업 하나는 {@link ChatJobs}의 작업 스레드 하나에서 처음부터 끝까지 돌므로 스레드에 단계 칸을 묶어 둔다.
 * 묶인 칸이 없으면(테스트·평가에서 AgentLoop를 바로 부를 때) 아무것도 하지 않는다.
 * 글은 코드가 정한 것만 쓴다. 모델이 지어낸 도구 이름이나 학생 말은 화면·로그로 나가지 않는다
 */
public final class ChatStage {

    /** code: READING(질문 읽기) | TOOL(도구 실행) | WRITING(답 쓰기), text: 화면에 그대로 보여 줄 글 */
    public record Now(String code, String text) {
    }

    public static final Now READING = new Now("READING", "질문을 읽고 있어요");
    public static final Now WRITING = new Now("WRITING", "답을 정리하고 있어요");
    static final Now TOOL_DEFAULT = new Now("TOOL", "필요한 정보를 찾고 있어요");

    private static final Map<String, String> TOOL_TEXT = Map.ofEntries(
            Map.entry("find_available_rooms", "빈방을 찾고 있어요"),
            Map.entry("room_status", "지금 방 현황을 보고 있어요"),
            Map.entry("my_reservations", "내 예약을 보고 있어요"),
            Map.entry("usage_rules", "이용 규칙을 보고 있어요"),
            Map.entry("my_schedule", "시간표를 보고 있어요"),
            Map.entry("week_plan", "이번 주 시간표와 빈방을 맞춰 보고 있어요"),
            Map.entry("create_reservation", "예약 확인 카드를 만들고 있어요"),
            Map.entry("start_now_reservation", "바로 쓰기 확인 카드를 만들고 있어요"),
            Map.entry("cancel_reservation", "취소 확인 카드를 만들고 있어요"),
            Map.entry("checkout_reservation", "퇴실 확인 카드를 만들고 있어요"),
            Map.entry("continue_reservation", "연장 확인 카드를 만들고 있어요"),
            Map.entry("campus_weather", "학교 날씨를 보고 있어요"),
            Map.entry("campus_shuttle", "셔틀 시간표를 보고 있어요"),
            Map.entry("city_bus_arrival", "버스 도착 정보를 보고 있어요"),
            Map.entry("cafeteria_crowd", "식당 혼잡도를 보고 있어요"));

    private static final ThreadLocal<AtomicReference<Now>> CURRENT = new ThreadLocal<>();

    private ChatStage() {
    }

    /** 작업 스레드가 작업을 시작할 때 이 작업의 단계 칸을 묶는다. 끝나면 {@link #unbind()} */
    static void bind(AtomicReference<Now> slot) {
        CURRENT.set(slot);
    }

    static void unbind() {
        CURRENT.remove();
    }

    public static void report(Now stage) {
        AtomicReference<Now> slot = CURRENT.get();
        if (slot != null) {
            slot.set(stage);
        }
    }

    /** 도구 이름은 목록에 있는 것만 글로 바꾼다. 모르는 이름은 같은 기본 글 */
    public static void tool(String name) {
        String text = name == null ? null : TOOL_TEXT.get(name);
        report(text == null ? TOOL_DEFAULT : new Now("TOOL", text));
    }
}
