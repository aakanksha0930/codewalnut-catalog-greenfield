package com.codewalnut.catalog;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CatalogService {
    private static final Set<String> CATEGORIES = Set.of("TOOLS", "OFFICE", "ELECTRONICS");

    private final MongoTemplate mongo;

    public CatalogService(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    public SearchResponse search(String q, String category, int page, int size) {
        String trimmedQuery = q == null ? "" : q.trim();
        String normalizedQuery = trimmedQuery.toLowerCase(Locale.ROOT);
        String normalizedCategory = category == null ? "" : category.trim();

        if (trimmedQuery.length() > 80) {
            throw badRequest("q must be at most 80 characters");
        }
        // MongoDB cannot encode NUL inside a regular expression; reject it instead of failing with a 500.
        if (trimmedQuery.indexOf('\0') >= 0) {
            throw badRequest("q contains an unsupported character");
        }
        if (!normalizedCategory.isEmpty() && !CATEGORIES.contains(normalizedCategory)) {
            throw badRequest("category must be TOOLS, OFFICE, or ELECTRONICS");
        }
        if (page < 0 || page > 1000) {
            throw badRequest("page must be between 0 and 1000");
        }
        if (size < 1 || size > 100) {
            throw badRequest("size must be between 1 and 100");
        }

        Criteria criteria = Criteria.where("active").is(true);
        if (!normalizedQuery.isEmpty()) {
            // Quoting makes regex characters literal; the ^ anchor lets MongoDB use an index range.
            criteria.and("nameKey").regex(Pattern.compile("^" + Pattern.quote(normalizedQuery)));
        }
        if (!normalizedCategory.isEmpty()) {
            criteria.and("category").is(normalizedCategory);
        }

        long total = mongo.count(Query.query(criteria), Product.class);
        Query pageQuery = Query.query(criteria)
            .with(Sort.by(Sort.Order.asc("nameKey"), Sort.Order.asc("id")))
            .skip((long) page * size)
            .limit(size);

        List<SearchResponse.ProductView> items = mongo.find(pageQuery, Product.class).stream()
            .map(SearchResponse.ProductView::from)
            .toList();
        long totalPages = total == 0 ? 0 : 1 + (total - 1) / size;
        return new SearchResponse(items, page, size, total, totalPages);
    }

    public void setVisibility(String id, boolean active) {
        Query query = Query.query(Criteria.where("_id").is(id));
        Update update = Update.update("active", active);
        if (mongo.updateFirst(query, update, Product.class).getMatchedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
