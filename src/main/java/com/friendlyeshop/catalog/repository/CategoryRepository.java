package com.friendlyeshop.catalog.repository;

import com.friendlyeshop.catalog.model.Category;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, UUID> {

    List<Category> findByOwnerAccountIdOrderBySortOrderAscNameAsc(UUID ownerAccountId);

    boolean existsByOwnerAccountId(UUID ownerAccountId);

    Optional<Category> findByIdAndOwnerAccountId(UUID id, UUID ownerAccountId);

    Optional<Category> findByOwnerAccountIdAndNameIgnoreCase(UUID ownerAccountId, String name);
}
