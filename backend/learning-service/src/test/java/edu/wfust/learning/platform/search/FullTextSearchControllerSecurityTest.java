package edu.wfust.learning.platform.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(FullTextSearchControllerSecurityTest.Config.class)
@WebAppConfiguration
class FullTextSearchControllerSecurityTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Config {
        @Bean
        LongTextSearchService searchService() {
            var mock = mock(LongTextSearchService.class);
            when(mock.search(7L, false, "测试", null, 10)).thenReturn(
                    new SearchModels.FullTextSearchResponse("测试", SearchModels.ENGINE_MYSQL_FALLBACK, 0L, 1L, List.of())
            );
            when(mock.status()).thenReturn(
                    new SearchModels.SearchIndexStatus(false, false, SearchModels.ENGINE_MYSQL_FALLBACK, "slp_longtext_v1", "slp_cn_analyzer", "", "", 0L, "fallback", Instant.now())
            );
            when(mock.reindexAll()).thenReturn(
                    new SearchModels.ReindexResult(true, SearchModels.ENGINE_ELASTICSEARCH, "slp_longtext_v1", 5L, 12L, Map.of("NOTE", 5L), "ok")
            );
            return mock;
        }

        @Bean
        FullTextSearchController controller(LongTextSearchService searchService) {
            return new FullTextSearchController(searchService);
        }

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            return http.csrf(c -> c.disable())
                    .exceptionHandling(e -> e.authenticationEntryPoint((req, resp, ex) -> resp.setStatus(HttpStatus.UNAUTHORIZED.value())))
                    .authorizeHttpRequests(auth -> auth
                            .requestMatchers("/api/admin/**").hasRole("ADMIN")
                            .anyRequest().authenticated())
                    .build();
        }
    }

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void enforcesAuthAndAdminBoundariesOnSearchEndpoints() throws Exception {
        mvc.perform(get("/api/search/fulltext").param("q", "测试"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/search/fulltext").param("q", "测试").with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.engine").value("MYSQL_FALLBACK"));

        mvc.perform(post("/api/admin/search/reindex").with(user("7").roles("STUDENT")))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/admin/search/status").with(user("1").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexName").value("slp_longtext_v1"));

        mvc.perform(post("/api/admin/search/reindex").with(user("1").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIndexed").value(5));
    }
}
