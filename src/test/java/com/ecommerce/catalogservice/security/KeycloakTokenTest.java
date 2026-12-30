package com.ecommerce.catalogservice.security;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.TestJwtDecoderConfig;
import com.ecommerce.catalogservice.TestTokens;
import com.ecommerce.catalogservice.controller.ProductController;
import com.ecommerce.catalogservice.controller.SearchIndexController;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.service.CatalogAdminService;
import com.ecommerce.catalogservice.service.CatalogQueryService;
import com.ecommerce.catalogservice.service.SearchIndexInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real signed tokens through the real security chain: shaped like Keycloak's, checked by an RS256 decoder that
 * trusts only the test key and the realm's issuer. Proves the realm role admin reaches hasRole("admin") and that
 * browsing stays public.
 */
@WebMvcTest(controllers = {ProductController.class, SearchIndexController.class})
@Import({SecurityConfig.class, TestJwtDecoderConfig.class})
class KeycloakTokenTest {

    private static final String NEW_PRODUCT = """
            {"id":"granola","title":"Granola","description":"Oat clusters","category":"cereal",
             "price":5.49,"availableQuantity":20}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CatalogQueryService queries;
    @MockitoBean
    private CatalogAdminService admin;
    @MockitoBean
    private SearchIndexInitializer searchIndex;

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void adminRealmRoleCreatesAProduct() throws Exception {
        when(admin.create(any())).thenReturn(ProductResponse.from(TestData.item("granola", "5.49", 20)));

        mvc.perform(post("/products").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin()))
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isCreated());
    }

    @Test
    void adminRealmRoleChangesStockAndRebuildsTheIndex() throws Exception {
        when(admin.updateStock(eq("weetabix"), any())).thenReturn(new StockResponse("weetabix", 23, StockStatus.IN_STOCK));
        when(searchIndex.rebuild()).thenReturn(5L);

        mvc.perform(patch("/products/weetabix/stock").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"adjustBy\":20}"))
                .andExpect(status().isOk());
        mvc.perform(post("/admin/search-index/rebuild").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isOk());
    }

    @Test
    void customerTokenCannotChangeTheCatalog() throws Exception {
        mvc.perform(post("/products").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.customer()))
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/search-index/rebuild").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.customer())))
                .andExpect(status().isForbidden());
        verifyNoInteractions(admin, searchIndex);
    }

    @Test
    void oldCatalogAdminScopeAloneIsNoLongerAdmin() throws Exception {
        mvc.perform(post("/products").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.adminScopeOnly("catalog.admin")))
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isForbidden());
        verifyNoInteractions(admin);
    }

    @Test
    void badTokensAre401OnChanges() throws Exception {
        for (String token : List.of(TestTokens.expired(), TestTokens.forged(), TestTokens.otherIssuer(),
                TestTokens.oldHs256(), "not-a-jwt")) {
            mvc.perform(post("/products").header(HttpHeaders.AUTHORIZATION, bearer(token))
                            .contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(admin);
    }

    @Test
    void browsingStaysPublicWithOrWithoutAToken() throws Exception {
        when(queries.search(null, null, 0, 20)).thenReturn(PageResponse.of(List.of(), 0, 20, 0));

        mvc.perform(get("/products")).andExpect(status().isOk());
        mvc.perform(get("/products").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.customer())))
                .andExpect(status().isOk());
        mvc.perform(get("/products").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.expired())))
                .andExpect(status().isOk());
    }
}
