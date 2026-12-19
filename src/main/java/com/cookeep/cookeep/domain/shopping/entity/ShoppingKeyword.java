package com.cookeep.cookeep.domain.shopping.entity;

import com.cookeep.cookeep.common.entity.BaseEntity;
import com.cookeep.cookeep.domain.ingredient.common.domain.Category;
import com.cookeep.cookeep.domain.ingredient.defaultingredient.entity.DefaultIngredient;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 쿠팡 검색 대상 재료 (고정 기준 데이터, V15 시드 80행)
 * - 탭: category O, displayOrder O
 * - 예비: category O, isReserve = true (이번 주 재료와 겹치는 탭을 그 주에만 대신함)
 * - 이번 주 재료 후보 전용: category NULL
 */
@Entity
@Table(name = "shopping_keywords",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_shopping_keywords_default_ingredient_id",
                        columnNames = {"default_ingredient_id"}),
                @UniqueConstraint(name = "uk_shopping_keywords_category_display_order",
                        columnNames = {"category", "display_order"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ShoppingKeyword extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "shopping_keyword_id")
    private Long id;

    // 기본 재료 연결. DB에 없는 재료(ex. 그릭요거트)는 NULL
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_ingredient_id")
    private DefaultIngredient defaultIngredient;

    // 탭 이름이자 "이번 주는 {이름}을 활용해 볼까요?" 표시명
    @Column(name = "display_name", nullable = false, length = 50)
    private String displayName;

    // 쿠팡 검색어 (API 단계)
    @Column(name = "search_keyword", nullable = false, length = 100)
    private String searchKeyword;

    // 장보기 카테고리. NULL이면 탭이 아님.
    @Enumerated(EnumType.STRING)
    @Column(name = "category")
    private Category category;

    // 카테고리 안 탭 순서(1~10). 예비·후보 전용은 NULL
    @Column(name = "display_order")
    private Integer displayOrder;

    @Column(name = "is_reserve", nullable = false)
    private boolean isReserve;

    // 이번 주 재료 후보(62개) 여부
    @Column(name = "weekly_candidate", nullable = false)
    private boolean weeklyCandidate;

    @Builder
    public ShoppingKeyword(DefaultIngredient defaultIngredient, String displayName, String searchKeyword,
                           Category category, Integer displayOrder, boolean isReserve, boolean weeklyCandidate) {
        this.defaultIngredient = defaultIngredient;
        this.displayName = displayName;
        this.searchKeyword = searchKeyword;
        this.category = category;
        this.displayOrder = displayOrder;
        this.isReserve = isReserve;
        this.weeklyCandidate = weeklyCandidate;
    }
}
