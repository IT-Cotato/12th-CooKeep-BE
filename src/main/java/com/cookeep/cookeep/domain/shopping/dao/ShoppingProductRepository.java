package com.cookeep.cookeep.domain.shopping.dao;

import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ShoppingProductRepository extends JpaRepository<ShoppingProduct, Long> {

    // 여러 키워드의 상품을 한 번에 조회 (키워드별 최대 개수 자르기는 호출하는 쪽에서 한다)
    @Query("""
            SELECT p
            FROM ShoppingProduct p
            WHERE p.shoppingKeyword.id IN :keywordIds
            ORDER BY p.displayOrder ASC, p.id ASC
            """)
    List<ShoppingProduct> findAllByKeywordIdIn(@Param("keywordIds") Collection<Long> keywordIds);
}
