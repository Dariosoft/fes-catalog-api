package com.friendlyeshop.catalog.repository;

import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Page<Product> findByOwnerAccountIdAndDeletedAtIsNull(UUID ownerAccountId, Pageable pageable);

    Page<Product> findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
            UUID ownerAccountId, String name, Pageable pageable);

    Optional<Product> findByIdAndOwnerAccountIdAndDeletedAtIsNull(UUID id, UUID ownerAccountId);

    boolean existsByPublicId(String publicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") UUID id);

    List<Product> findByOwnerAccountIdAndStageAndDeletedAtIsNull(UUID ownerAccountId, ProductStage stage);

    /**
     * Returns every product visible in the public storefront. The ordering is supplied by the given
     * {@link Pageable} so callers keep control of the page size and the stable sort.
     */
    @Query("""
            select p from Product p
            where p.stage = :stage
              and p.deletedAt is null
              and p.ownerAccountId is not null
              and (p.stock is null or p.stock > :minimumStock)
            """)
    Page<Product> findPublished(
            @Param("stage") ProductStage stage,
            @Param("minimumStock") int minimumStock,
            Pageable pageable);

    /**
     * Same public visibility rules as {@link #findPublished}, restricted to names containing the given
     * text regardless of letter case. Accents stay significant.
     */
    @Query("""
            select p from Product p
            where p.stage = :stage
              and p.deletedAt is null
              and p.ownerAccountId is not null
              and (p.stock is null or p.stock > :minimumStock)
              and lower(p.name) like lower(concat('%', :name, '%'))
            """)
    Page<Product> findPublishedByName(
            @Param("stage") ProductStage stage,
            @Param("minimumStock") int minimumStock,
            @Param("name") String name,
            Pageable pageable);

    /**
     * Same public visibility rules as {@link #findPublished}, restricted to the publications of the given
     * seller. The equality on the owner implies a non-null owner, so no extra null check is needed.
     */
    @Query("""
            select p from Product p
            left join p.category c
            where p.stage = :stage
              and p.deletedAt is null
              and p.ownerAccountId = :sellerAccountId
              and (p.stock is null or p.stock > :minimumStock)
            order by case when c is null then 1 else 0 end asc,
                     c.sortOrder asc,
                     p.createdAt desc,
                     p.id asc
            """)
    Page<Product> findPublishedBySeller(
            @Param("stage") ProductStage stage,
            @Param("minimumStock") int minimumStock,
            @Param("sellerAccountId") UUID sellerAccountId,
            Pageable pageable);

    /**
     * Same seller-scoped visibility rules as {@link #findPublishedBySeller}, restricted to names containing
     * the given text regardless of letter case. Accents stay significant.
     */
    @Query("""
            select p from Product p
            left join p.category c
            where p.stage = :stage
              and p.deletedAt is null
              and p.ownerAccountId = :sellerAccountId
              and (p.stock is null or p.stock > :minimumStock)
              and lower(p.name) like lower(concat('%', :name, '%'))
            order by case when c is null then 1 else 0 end asc,
                     c.sortOrder asc,
                     p.createdAt desc,
                     p.id asc
            """)
    Page<Product> findPublishedBySellerAndName(
            @Param("stage") ProductStage stage,
            @Param("minimumStock") int minimumStock,
            @Param("sellerAccountId") UUID sellerAccountId,
            @Param("name") String name,
            Pageable pageable);

    /**
     * Returns a single public publication by its public identifier, applying the same visibility rules used by
     * {@link #findPublished}: published, not logically deleted, owned by an account and with unknown or
     * positive stock.
     */
    @Query("""
            select p from Product p
            where p.publicId = :publicId
              and p.stage = :stage
              and p.deletedAt is null
              and p.ownerAccountId is not null
              and (p.stock is null or p.stock > :minimumStock)
            """)
    Optional<Product> findPublicByPublicId(
            @Param("publicId") String publicId,
            @Param("stage") ProductStage stage,
            @Param("minimumStock") int minimumStock);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Product p set p.category = null where p.category.id = :categoryId")
    int clearCategory(@Param("categoryId") UUID categoryId);
}
