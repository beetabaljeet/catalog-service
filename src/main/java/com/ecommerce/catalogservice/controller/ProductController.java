package com.ecommerce.catalogservice.controller;

import com.ecommerce.catalogservice.model.CreateProductRequest;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductDetailResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.ecommerce.catalogservice.model.StockResponse;
import com.ecommerce.catalogservice.model.StockUpdateRequest;
import com.ecommerce.catalogservice.model.UpdateProductRequest;
import com.ecommerce.catalogservice.service.CatalogAdminService;
import com.ecommerce.catalogservice.service.CatalogQueryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;

/** Public browsing (no token) and admin changes (Keycloak realm role admin). See SecurityConfig. */
@RestController
public class ProductController {

    private final CatalogQueryService queries;
    private final CatalogAdminService admin;

    public ProductController(CatalogQueryService queries, CatalogAdminService admin) {
        this.queries = queries;
        this.admin = admin;
    }

    @GetMapping("/products")
    public PageResponse<ProductResponse> list(@RequestParam(required = false) String category,
                                              @RequestParam(defaultValue = "0") @Min(0) int page,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.search(null, category, page, size);
    }

    @GetMapping("/search")
    public PageResponse<ProductResponse> search(@RequestParam @NotBlank @Size(max = 200) String q,
                                                @RequestParam(required = false) String category,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.search(q, category, page, size);
    }

    @GetMapping("/products/{id}")
    public ProductDetailResponse product(@PathVariable String id) {
        return queries.product(id);
    }

    @GetMapping("/stock")
    public List<StockResponse> stock(@RequestParam @Size(min = 1, max = 100) List<String> ids) {
        return queries.stock(ids);
    }

    @PostMapping("/products")
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        ProductResponse created = admin.create(request);
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri()).body(created);
    }

    @PutMapping("/products/{id}")
    public ProductResponse update(@PathVariable String id, @Valid @RequestBody UpdateProductRequest request) {
        return admin.update(id, request);
    }

    @PatchMapping("/products/{id}/stock")
    public StockResponse updateStock(@PathVariable String id, @Valid @RequestBody StockUpdateRequest request) {
        return admin.updateStock(id, request);
    }
}
