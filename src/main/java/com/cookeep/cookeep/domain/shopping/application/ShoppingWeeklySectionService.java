package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingProductResponseDto;
import com.cookeep.cookeep.api.dto.response.WeeklyFeaturedIngredientResponseDto;
import com.cookeep.cookeep.api.dto.response.WeeklyFeaturedIngredientResponseDto.Ingredient;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 이번 주 재료 섹션 조회
 * - 데이터 없음 → ingredient null, products [] (에러 아님)
 * - DB 장애 등 예외는 잡지 않는다(500)
 * 트랜잭션을 붙이지 않는다. 이유는 WeeklyFeaturedIngredientProvider 참고.
 */
@Service
@RequiredArgsConstructor
public class ShoppingWeeklySectionService {

    private final WeeklyFeaturedIngredientProvider weeklyFeaturedIngredientProvider;
    private final ShoppingProductRepository shoppingProductRepository;

    public WeeklyFeaturedIngredientResponseDto getWeeklyIngredient() {
        LocalDate weekStart = weeklyFeaturedIngredientProvider.currentWeekStart();

        Optional<WeeklyFeaturedIngredient> weekly = weeklyFeaturedIngredientProvider.getOrPick(weekStart);
        if (weekly.isEmpty()) {
            return WeeklyFeaturedIngredientResponseDto.empty(weekStart);
        }

        // 키워드는 이미 로딩돼 있다(fetch join / findById)
        ShoppingKeyword keyword = weekly.get().getShoppingKeyword();

        return WeeklyFeaturedIngredientResponseDto.builder()
                .weekStartDate(weekStart)
                .ingredient(Ingredient.from(keyword))
                .products(findProducts(keyword.getId()))
                .build();
    }

    // display_order 순, 최대 10개
    private List<ShoppingProductResponseDto> findProducts(Long keywordId) {
        List<ShoppingProductResponseDto> products = new ArrayList<>();
        for (ShoppingProduct product : shoppingProductRepository.findAllByKeywordIdIn(List.of(keywordId))) {
            if (products.size() >= ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD) {
                break;
            }
            products.add(ShoppingProductResponseDto.from(product));
        }
        return products;
    }
}
