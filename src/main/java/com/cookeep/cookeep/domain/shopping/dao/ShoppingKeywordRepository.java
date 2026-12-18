package com.cookeep.cookeep.domain.shopping.dao;

import com.cookeep.cookeep.domain.ingredient.common.domain.Category;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ShoppingKeywordRepository extends JpaRepository<ShoppingKeyword, Long> {

    // 카테고리 탭 목록 (display_order가 있는 행만 탭이므로 예비 행은 제외됨)
    @Query("""
            SELECT k
            FROM ShoppingKeyword k
            WHERE k.category IN :categories
              AND k.displayOrder IS NOT NULL
            ORDER BY k.displayOrder ASC
            """)
    List<ShoppingKeyword> findTabsByCategoryIn(@Param("categories") Collection<Category> categories);

    // 카테고리의 예비 키워드(id 순). 이번 주 재료와 겹치는 탭을 대신함
    @Query("""
            SELECT k
            FROM ShoppingKeyword k
            WHERE k.category = :category
              AND k.isReserve = true
            ORDER BY k.id ASC
            """)
    List<ShoppingKeyword> findReservesByCategory(@Param("category") Category category);
}
