package com.codewalnut.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.mongodb.client.result.UpdateResult;
import org.mockito.ArgumentCaptor;

class CatalogServiceTest {
    private MongoTemplate mongo;
    private CatalogService service;

    @BeforeEach
    void setUp() {
        mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        service = new CatalogService(mongo);
    }

    @Test
    void searchNormalizesFiltersAndPaginatesInMongo() {
        Product first = new Product("FIX-003", "Alpha Driver", "alpha driver", "TOOLS", 9000, true);
        when(mongo.count(any(Query.class), eq(Product.class))).thenReturn(3L);
        when(mongo.find(any(Query.class), eq(Product.class))).thenReturn(List.of(first));

        SearchResponse response = service.search(" ALPHA ", " TOOLS ", 1, 2);

        assertEquals(List.of(SearchResponse.ProductView.from(first)), response.items());
        assertEquals(1, response.page());
        assertEquals(2, response.size());
        assertEquals(3, response.total());
        assertEquals(2, response.totalPages());

        ArgumentCaptor<Query> countQuery = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(countQuery.capture(), eq(Product.class));
        Document filter = countQuery.getValue().getQueryObject();
        assertEquals(true, filter.getBoolean("active"));
        assertEquals("TOOLS", filter.getString("category"));
        assertTrue(filter.get("nameKey").toString().contains("\\Qalpha\\E"));
        assertEquals(0, countQuery.getValue().getSkip());
        assertEquals(0, countQuery.getValue().getLimit());

        ArgumentCaptor<Query> findQuery = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(findQuery.capture(), eq(Product.class));
        assertEquals(2, findQuery.getValue().getSkip());
        assertEquals(2, findQuery.getValue().getLimit());
        assertEquals(1, findQuery.getValue().getSortObject().getInteger("nameKey"));
        assertEquals(1, findQuery.getValue().getSortObject().getInteger("id"));
    }

    @Test
    void searchTreatsRegexCharactersAsLiteralAndReturnsZeroPagesWhenEmpty() {
        when(mongo.count(any(Query.class), eq(Product.class))).thenReturn(0L);
        when(mongo.find(any(Query.class), eq(Product.class))).thenReturn(List.of());

        SearchResponse response = service.search(" .* ", "", 0, 20);

        assertTrue(response.items().isEmpty());
        assertEquals(0, response.total());
        assertEquals(0, response.totalPages());
        ArgumentCaptor<Query> countQuery = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(countQuery.capture(), eq(Product.class));
        assertTrue(countQuery.getValue().getQueryObject().get("nameKey").toString().contains("\\Q.*\\E"));
    }

    @Test
    void outOfRangePageKeepsExactTotals() {
        when(mongo.count(any(Query.class), eq(Product.class))).thenReturn(3L);
        when(mongo.find(any(Query.class), eq(Product.class))).thenReturn(List.of());

        SearchResponse response = service.search("alpha", "TOOLS", 2, 2);

        assertTrue(response.items().isEmpty());
        assertEquals(3, response.total());
        assertEquals(2, response.totalPages());
    }

    @Test
    void rejectsInvalidSearchInputsBeforeQueryingMongo() {
        assertBadRequest(() -> service.search("x".repeat(81), "", 0, 20));
        assertBadRequest(() -> service.search("a\0b", "", 0, 20));
        assertBadRequest(() -> service.search("", "TO", 0, 20));
        assertBadRequest(() -> service.search("", "", -1, 20));
        assertBadRequest(() -> service.search("", "", 1001, 20));
        assertBadRequest(() -> service.search("", "", 0, 0));
        assertBadRequest(() -> service.search("", "", 0, 101));
        verifyNoInteractions(mongo);
    }

    @Test
    void visibilityUpdateSetsOnlyActiveAndReturnsNotFoundForUnknownProduct() {
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Product.class)))
            .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        service.setVisibility("FIX-001", false);

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(query.capture(), update.capture(), eq(Product.class));
        assertEquals("FIX-001", query.getValue().getQueryObject().getString("_id"));
        assertEquals(false, ((Document) update.getValue().getUpdateObject().get("$set")).getBoolean("active"));

        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Product.class)))
            .thenReturn(UpdateResult.acknowledged(0, 0L, null));
        ResponseStatusException exception = assertThrows(
            ResponseStatusException.class, () -> service.setVisibility("missing", true));
        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
    }

    private static void assertBadRequest(Runnable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
    }
}
