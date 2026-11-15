package kr.ac.chosun.mspace.assistant.mcp.campus.application;

/** WMO 날씨 코드 → 한국어 한 단어 (Open-Meteo 문서의 표) */
public final class WeatherCode {

    private WeatherCode() {
    }

    public static String korean(Integer code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case 0 -> "맑음";
            case 1, 2 -> "구름 조금";
            case 3 -> "흐림";
            case 45, 48 -> "안개";
            case 51, 52, 53, 54, 55, 56, 57 -> "이슬비";
            case 61, 62, 63, 64, 65, 66, 67, 80, 81, 82 -> "비";
            case 71, 72, 73, 74, 75, 76, 77, 85, 86 -> "눈";
            case 95, 96, 97, 98, 99 -> "뇌우";
            default -> "알 수 없음";
        };
    }
}
