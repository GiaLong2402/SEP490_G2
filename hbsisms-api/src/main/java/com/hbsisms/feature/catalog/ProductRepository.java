package com.hbsisms.feature.catalog;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    long countByCategory_Id(Long categoryId);

    /** Số dòng đang dùng sản phẩm (quy cách, định mức, đánh giá, lệnh SX) — 0 thì xoá được an toàn. */
    @Query("""
            select (select count(v) from ProductVariant v where v.product.id = :productId)
                 + (select count(b) from ProductBomLine b
                        where b.product.id = :productId or b.componentProduct.id = :productId)
                 + (select count(r) from ProductReview r where r.product.id = :productId)
                 + (select count(o) from ProductionOrder o where o.product.id = :productId)
            from Product p where p.id = :productId
            """)
    long countUsages(@Param("productId") Long productId);

    boolean existsByCategory_Id(Long categoryId);

    boolean existsByUnit_Id(Long unitId);

    boolean existsByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Long id);

    boolean existsBySlugIgnoreCase(String slug);

    boolean existsBySlugIgnoreCaseAndIdNot(String slug, Long id);

    @EntityGraph(attributePaths = {"category", "unit"})
    Optional<Product> findWithCategoryById(Long id);

    @EntityGraph(attributePaths = {"category", "unit"})
    Optional<Product> findWithCategoryBySlugIgnoreCase(String slug);

    Optional<Product> findByCodeIgnoreCase(String code);
}
