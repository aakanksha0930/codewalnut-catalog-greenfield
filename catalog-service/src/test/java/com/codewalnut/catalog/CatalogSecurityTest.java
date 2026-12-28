package com.codewalnut.catalog;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WebMvcTest(value = CatalogController.class, properties = "app.jwt-secret=test-only-signing-key-with-at-least-32-bytes")
@Import(SecurityConfig.class)
class CatalogSecurityTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CatalogService service;

    @MockitoBean
    private MongoTemplate mongo;

    @BeforeEach
    void setUp() {
        when(service.search("", "", 0, 20)).thenReturn(new SearchResponse(List.of(), 0, 20, 0, 0));
    }

    @Test
    void unauthenticatedSearchIsRejected() throws Exception {
        mvc.perform(get("/api/products/search"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void viewerCanSearchButCannotChangeVisibility() throws Exception {
        var viewer = jwt().authorities(new SimpleGrantedAuthority("ROLE_VIEWER"));

        mvc.perform(get("/api/products/search").with(viewer))
            .andExpect(status().isOk());
        mvc.perform(patch("/api/products/FIX-001/visibility")
                .with(viewer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
            .andExpect(status().isForbidden());
    }

    @Test
    void adminCanChangeVisibility() throws Exception {
        mvc.perform(patch("/api/products/FIX-001/visibility")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
            .andExpect(status().isNoContent());
        verify(service).setVisibility("FIX-001", false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "{\"active\":null}", "{\"active\":\"false\"}", "{\"active\":0}", "{\"active\":\"abc\"}"})
    void nonBooleanVisibilityIsRejected(String body) throws Exception {
        org.mockito.Mockito.clearInvocations(service);
        mvc.perform(patch("/api/products/FIX-001/visibility")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoMoreInteractions(service);
    }
}
