package com.cookeep.cookeep.domain.shopping.entity;

import com.cookeep.cookeep.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 주차별 이번 주 재료
 * week_start_date UNIQUE로 한 주에 재료 하나를 DB 수준에서 보장한다(재시작·동시 요청 대비).
 */
@Entity
@Table(name = "weekly_featured_ingredients",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_weekly_featured_ingredients_week_start_date",
                columnNames = {"week_start_date"}
        ))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WeeklyFeaturedIngredient extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "weekly_featured_ingredient_id")
    private Long id;

    // 그 주 월요일 (Asia/Seoul)
    @Column(name = "week_start_date", nullable = false)
    private LocalDate weekStartDate;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shopping_keyword_id", nullable = false)
    private ShoppingKeyword shoppingKeyword;

    @Builder
    public WeeklyFeaturedIngredient(LocalDate weekStartDate, ShoppingKeyword shoppingKeyword) {
        this.weekStartDate = weekStartDate;
        this.shoppingKeyword = shoppingKeyword;
    }
}
