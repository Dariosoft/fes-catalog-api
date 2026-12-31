package com.friendlyeshop.catalog.repository;

import com.friendlyeshop.catalog.model.StockAdjustment;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockAdjustmentRepository extends JpaRepository<StockAdjustment, UUID> {

    @EntityGraph(attributePaths = "items")
    Optional<StockAdjustment> findDetailedByCommandId(UUID commandId);
}
