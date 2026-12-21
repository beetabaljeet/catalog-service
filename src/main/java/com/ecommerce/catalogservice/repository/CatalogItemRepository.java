package com.ecommerce.catalogservice.repository;

import com.ecommerce.catalogservice.model.CatalogItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface CatalogItemRepository extends JpaRepository<CatalogItem, String> {

    /**
     * Takes stock only if enough is left, in one statement. Postgres locks the row, so when two orders race for
     * the last unit on different pods, the second UPDATE waits, re-reads the row and matches nothing.
     * Returns 1 if the stock was taken, 0 if not.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE catalog_items
            SET available_quantity = available_quantity - :quantity, version = version + 1, updated_at = :now
            WHERE id = :id AND active AND available_quantity >= :quantity""", nativeQuery = true)
    int reserve(@Param("id") String id, @Param("quantity") int quantity, @Param("now") Instant now);

    /** Puts stock back. Also used by admin adjustments; never lets the count drop below zero. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE catalog_items
            SET available_quantity = available_quantity + :quantity, version = version + 1, updated_at = :now
            WHERE id = :id AND available_quantity + :quantity >= 0""", nativeQuery = true)
    int addStock(@Param("id") String id, @Param("quantity") int quantity, @Param("now") Instant now);

    Page<CatalogItem> findByActiveTrue(Pageable pageable);

    Page<CatalogItem> findByActiveTrueAndCategoryIgnoreCase(String category, Pageable pageable);

    /** Database fallback for search when OpenSearch is off or down. */
    @Query("""
            SELECT i FROM CatalogItem i
            WHERE i.active = true
              AND (:category IS NULL OR LOWER(i.category) = LOWER(CAST(:category AS string)))
              AND (LOWER(i.title) LIKE LOWER(CONCAT('%', CAST(:q AS string), '%'))
                   OR LOWER(COALESCE(i.description, '')) LIKE LOWER(CONCAT('%', CAST(:q AS string), '%')))""")
    Page<CatalogItem> searchActive(@Param("q") String q, @Param("category") String category, Pageable pageable);
}
