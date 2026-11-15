package kr.ac.chosun.mspace.assistant.mcp.campus.application;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** 예보 서버 어댑터 둘 중 하나만 빈으로 올린다. 규칙은 {@link CampusProperties.Weather#resolve} 하나로 같다 */
public final class WeatherProviderCondition {

    private WeatherProviderCondition() {
    }

    static String resolved(ConditionContext context) {
        var env = context.getEnvironment();
        return CampusProperties.Weather.resolve(env.getProperty("mspace.campus.weather.provider"),
                env.getProperty("mspace.campus.weather.service-key"));
    }

    /** 기상청 단기예보 */
    public static final class Kma implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return CampusProperties.Weather.KMA.equals(resolved(context));
        }
    }

    /** Open-Meteo */
    public static final class OpenMeteo implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return CampusProperties.Weather.OPEN_METEO.equals(resolved(context));
        }
    }
}
