package kr.ac.chosun.mspace.assistant.mcp.campus.application;

/**
 * 나갈 때 안내의 셔틀 한 대. 노선 여럿 중 가장 먼저 오는(아침은 늦어도 탈) 하나만.
 *
 * @param route     노선 이름에서 "버스"를 뗀 것 (예: "본관 순환")
 * @param nextAt    출발 시각 HH:mm. 수시 운행이라 정확한 시각이 없으면 null
 * @param inMinutes 기준 시각부터 출발까지 분. 수시 운행이면 null
 * @param note      수시 운행이면 "5~10분 간격으로 와요", 아니면 null
 */
public record NextShuttle(String route, String nextAt, Integer inMinutes, String note) {

    public static final String FREQUENT_NOTE = "5~10분 간격으로 와요";
}
