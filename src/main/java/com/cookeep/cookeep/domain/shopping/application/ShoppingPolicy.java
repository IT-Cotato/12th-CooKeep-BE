package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.domain.ingredient.common.domain.Category;

import java.util.List;

/**
 * 장보기 화면 정책 상수
 */
public final class ShoppingPolicy {

    // 카테고리 섹션에 보여줄 카테고리와 순서
    public static final List<Category> CATEGORIES = List.of(
            Category.VEGETABLE,
            Category.MEAT,
            Category.DAIRY_EGG,
            Category.READY_MEAL
    );

    // 키워드(탭)당 최대 상품 수 (쿠팡 검색 API limit 최대 10에 맞춤)
    public static final int MAX_PRODUCTS_PER_KEYWORD = 10;

    // 이번 주 재료를 뽑을 때 제외할 최근 주 수 (이번 주를 뺀 직전 N주에 뽑힌 재료는 피한다)
    public static final int RECENT_EXCLUDE_WEEKS = 4;

    private ShoppingPolicy() {
    }
}
