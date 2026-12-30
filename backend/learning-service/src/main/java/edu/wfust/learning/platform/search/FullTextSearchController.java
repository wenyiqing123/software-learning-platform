package edu.wfust.learning.platform.search;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全站长文本全文检索与管理端索引运维控制器。
 */
@RestController
public class FullTextSearchController {
    private final LongTextSearchService searchService;

    public FullTextSearchController(LongTextSearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping("/api/search/fulltext")
    @PreAuthorize("isAuthenticated()")
    public SearchModels.FullTextSearchResponse search(
            Authentication auth,
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(name = "type", required = false) String type,
            @RequestParam(name = "limit", defaultValue = "10") int limit
    ) {
        long userId = Long.parseLong(auth.getName());
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return searchService.search(userId, isAdmin, query, type, limit);
    }

    @GetMapping("/api/admin/search/status")
    @PreAuthorize("hasRole('ADMIN')")
    public SearchModels.SearchIndexStatus status() {
        return searchService.status();
    }

    @PostMapping("/api/admin/search/reindex")
    @PreAuthorize("hasRole('ADMIN')")
    public SearchModels.ReindexResult reindex() {
        return searchService.reindexAll();
    }
}
