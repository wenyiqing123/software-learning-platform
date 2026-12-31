package edu.wfust.learning.platform;

import edu.wfust.learning.platform.search.ElasticsearchProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties(ElasticsearchProperties.class)
@MapperScan(basePackages = {"edu.wfust.learning.platform.mapper", "edu.wfust.learning.platform.auth", "edu.wfust.learning.platform.notes", "edu.wfust.learning.platform.search", "edu.wfust.learning.platform.checkin"}, annotationClass = org.apache.ibatis.annotations.Mapper.class)
public class LearningServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(LearningServiceApplication.class, args);
    }
}
