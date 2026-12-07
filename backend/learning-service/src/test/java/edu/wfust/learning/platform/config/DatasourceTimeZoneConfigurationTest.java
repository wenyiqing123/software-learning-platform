package edu.wfust.learning.platform.config;

import com.mysql.cj.conf.ConnectionUrl;
import com.mysql.cj.conf.DefaultPropertySet;
import com.mysql.cj.conf.PropertyKey;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class DatasourceTimeZoneConfigurationTest {
    @Test
    void datasourceUrlUsesNumericUtcOffsetForSessionTimeZone() throws IOException {
        var environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of()));
        var yaml = new YamlPropertySourceLoader();
        environment.getPropertySources().addLast(yaml.load("application", new ClassPathResource("application.yml")).getFirst());

        var jdbcUrl = environment.getProperty("spring.datasource.url");
        assertThat(jdbcUrl).isNotBlank();

        var connectionUrl = ConnectionUrl.getConnectionUrlInstance(jdbcUrl, null);
        var properties = new DefaultPropertySet();
        properties.initializeProperties(connectionUrl.getMainHost().exposeAsProperties());

        assertThat(properties.getBooleanProperty(PropertyKey.forceConnectionTimeZoneToSession).getValue())
                .isTrue();

        // Using a numeric offset guarantees SET SESSION time_zone works even when MySQL lacks loaded tz tables.
        var connectionTimeZone = properties.getStringProperty(PropertyKey.connectionTimeZone).getValue();
        assertThat(connectionTimeZone).isEqualTo("+08:00");

        var normalizedZone = TimeZone.getTimeZone(ZoneId.of(connectionTimeZone)).toZoneId().normalized();
        assertThat(normalizedZone).isInstanceOf(ZoneOffset.class).isEqualTo(ZoneOffset.of("+08:00"));
    }
}
