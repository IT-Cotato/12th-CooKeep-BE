package com.cookeep.cookeep.domain.shopping.dao;

import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShoppingProductRepository extends JpaRepository<ShoppingProduct, Long> {
}
