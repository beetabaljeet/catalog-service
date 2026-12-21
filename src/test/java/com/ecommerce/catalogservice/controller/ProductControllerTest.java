package com.ecommerce.catalogservice.controller;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.exception.ProductAlreadyExistsException;
import com.ecommerce.catalogservice.exception.ProductNotFoundException;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductDetailResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockStatus;
import com.ecommerce.catalogservice.model.StockUpdateRequest;
import com.ecommerce.catalogservice.security.SecurityConfig;
import com.ecommerce.catalogservice.service.CatalogAdminService;
import com.ecommerce.catalogservice.service.CatalogQueryService;
import com.ecommerce.catalogservice.service.SearchIndexInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ProductController.class, SearchIndexController.class})
@Import(SecurityConfig.class)
class ProductControllerTest {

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
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void guestsCanBrowseWithoutAToken() throws Exception {
        ProductResponse weetabix = ProductResponse.from(TestData.item("weetabix", "9.98", 3));
        when(queries.search(null, "cereal", 0, 20)).thenReturn(PageResponse.of(List.of(weetabix), 0, 20, 1));
        when(queries.search("wheat", null, 0, 20)).thenReturn(PageResponse.of(List.of(weetabix), 0, 20, 1));
        when(queries.product("weetabix")).thenReturn(ProductDetailResponse.of(weetabix,
                new StockResponse("weetabix", 3, StockStatus.LOW_STOCK)));
        when(queries.stock(List.of("weetabix", "cornflakes"))).thenReturn(List.of(
                new StockResponse("weetabix", 3, StockStatus.LOW_STOCK)));

        mvc.perform(get("/products").param("category", "cereal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value("weetabix"))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/search").param("q", "wheat")).andExpect(status().isOk());
        mvc.perform(get("/products/weetabix"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockStatus").value("LOW_STOCK"))
                .andExpect(jsonPath("$.price").value(9.98));
        mvc.perform(get("/stock").param("ids", "weetabix,cornflakes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].availableQuantity").value(3));
    }

    @Test
    void anExpiredTokenDoesNotBlockBrowsing() throws Exception {
        when(queries.search(null, null, 0, 20)).thenReturn(PageResponse.of(List.of(), 0, 20, 0));

        mvc.perform(get("/products").header("Authorization", "Bearer expired.or.broken"))
                .andExpect(status().isOk());
        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void badPagingOrMissingQueryIsABadRequest() throws Exception {
        mvc.perform(get("/products").param("size", "500")).andExpect(status().isBadRequest());
        mvc.perform(get("/search")).andExpect(status().isBadRequest());
    }

    @Test
    void unknownProductIs404() throws Exception {
        when(queries.product("granola")).thenThrow(new ProductNotFoundException("granola"));

        mvc.perform(get("/products/granola"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Product granola not found"));
    }

    @Test
    void changesNeedATokenWithTheAdminScope() throws Exception {
        mvc.perform(post("/products").contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/products").with(jwt()).contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/products/weetabix/stock").with(jwt()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustBy\":5}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/search-index/rebuild")).andExpect(status().isUnauthorized());
        verifyNoInteractions(admin, searchIndex);
    }

    @Test
    void adminCreatesAProduct() throws Exception {
        when(admin.create(any())).thenReturn(ProductResponse.from(TestData.item("granola", "5.49", 20)));

        mvc.perform(post("/products").with(admin()).contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/products/granola"))
                .andExpect(jsonPath("$.id").value("granola"));
    }

    @Test
    void invalidProductIs400AndDuplicateIs409() throws Exception {
        mvc.perform(post("/products").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"bad id!\",\"title\":\"\",\"category\":\"cereal\",\"price\":-1,\"availableQuantity\":1}"))
                .andExpect(status().isBadRequest());
        when(admin.create(any())).thenThrow(new ProductAlreadyExistsException("granola"));
        mvc.perform(post("/products").with(admin()).contentType(MediaType.APPLICATION_JSON).content(NEW_PRODUCT))
                .andExpect(status().isConflict());
    }

    @Test
    void adminUpdatesDetailsAndStock() throws Exception {
        when(admin.update(eq("weetabix"), any())).thenReturn(ProductResponse.from(TestData.item("weetabix", "10.49", 3)));
        when(admin.updateStock("weetabix", new StockUpdateRequest(null, 20)))
                .thenReturn(new StockResponse("weetabix", 23, StockStatus.IN_STOCK));

        mvc.perform(put("/products/weetabix").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Weetabix\",\"category\":\"cereal\",\"price\":10.49,\"active\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(10.49));
        mvc.perform(patch("/products/weetabix/stock").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustBy\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(23));
    }

    @Test
    void stockEditRacingAnOrderIs409() throws Exception {
        when(admin.updateStock(eq("weetabix"), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException("CatalogItem", "weetabix"));

        mvc.perform(patch("/products/weetabix/stock").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"availableQuantity\":10}"))
                .andExpect(status().isConflict());
    }

    @Test
    void adminRebuildsTheSearchIndex() throws Exception {
        when(searchIndex.rebuild()).thenReturn(5L);

        mvc.perform(post("/admin/search-index/rebuild").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexed").value(5));
        verify(searchIndex).rebuild();
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority(SecurityConfig.ADMIN_AUTHORITY));
    }
}
