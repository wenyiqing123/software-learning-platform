package edu.wfust.learning.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RedisDatabaseConfigurationTest {
    @Test
    void redisDatabaseDefaultsToTwoAndCanBeOverridden() throws IOException {
        assertThat(redisDatabase(Map.of())).isEqualTo("2");
        assertThat(redisDatabase(Map.of("REDIS_DATABASE", "5"))).isEqualTo("5");
    }

    private String redisDatabase(Map<String, Object> variables) throws IOException {
        var environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", variables));
        var yaml = new YamlPropertySourceLoader();
        environment.getPropertySources().addLast(yaml.load("application", new ClassPathResource("application.yml")).getFirst());
        return environment.getProperty("spring.data.redis.database");
    }
}
