package kr.ac.chosun.mspace.assistant.agent.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChatStageTest {

    @AfterEach
    void tearDown() {
        ChatStage.unbind();
    }

    @Test
    @DisplayName("도구 이름은 정해 둔 글로 바꾸고, 목록에 없는 이름(모델이 지어낸 이름)은 기본 글만 보여 준다")
    void toolText() {
        // given
        AtomicReference<ChatStage.Now> slot = new AtomicReference<>(ChatStage.READING);
        ChatStage.bind(slot);

        // when, then
        ChatStage.tool("my_reservations");
        assertThat(slot.get()).isEqualTo(new ChatStage.Now("TOOL", "내 예약을 보고 있어요"));
        ChatStage.tool("내일 3시 홍길동 예약해");
        assertThat(slot.get().text()).isEqualTo("필요한 정보를 찾고 있어요").doesNotContain("홍길동");
        ChatStage.report(ChatStage.WRITING);
        assertThat(slot.get().code()).isEqualTo("WRITING");
    }

    @Test
    @DisplayName("묶인 칸이 없으면(평가·테스트에서 AgentLoop를 바로 부를 때) 단계 알림은 아무 일도 하지 않는다")
    void noSlotIsNoop() {
        assertThatCode(() -> {
            ChatStage.tool("find_available_rooms");
            ChatStage.report(ChatStage.READING);
        }).doesNotThrowAnyException();
    }
}
