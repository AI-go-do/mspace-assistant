package kr.ac.chosun.mspace.assistant.mcp.campus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import kr.ac.chosun.mspace.assistant.mcp.campus.application.CampusProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** 실제 application.yml의 학교 셔틀 시간표를 그대로 읽는다 (가짜 시간표가 아니라 배포되는 값을 시험하려고) */
final class SchoolTimetable {

    private SchoolTimetable() {
    }

    static CampusProperties props() {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("app", new ClassPathResource("application.yml"));
            Binder binder = new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
            return binder.bind("mspace.campus", CampusProperties.class).get();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
