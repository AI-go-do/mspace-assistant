package kr.ac.chosun.mspace.assistant.mcp.campus.application;

/**
 * 나갈 때 안내의 셔틀 한 대. 노선 여럿 중 가장 먼저 오는(아침은 늦어도 탈) 하나만.
 *
 * @param route     노선 이름에서 "버스"를 뗀 것 (예: "본관 순환")
 * @param nextAt    출발 시각 HH:mm. 수시 운행 중이면 null, 곧 시작하는 수시 운행이면 그 시작 시각
 * @param inMinutes 기준 시각부터 출발(또는 수시 운행 시작)까지 분. 수시 운행 중이면 null
 * @param note      수시 운행이면 "5~10분 간격으로 와요", 아니면 null
 */
public record NextShuttle(String route, String nextAt, Integer inMinutes, String note) {

    public static final String FREQUENT_NOTE = "5~10분 간격으로 와요";
}
