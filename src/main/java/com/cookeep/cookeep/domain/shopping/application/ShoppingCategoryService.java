package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto;
import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto.CategorySection;
import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto.KeywordTab;
import com.cookeep.cookeep.api.dto.response.ShoppingProductResponseDto;
import com.cookeep.cookeep.domain.ingredient.common.domain.Category;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingKeywordRepository;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 장보기 카테고리 섹션 조회
 * 트랜잭션을 붙이지 않는다. 이유는 WeeklyFeaturedIngredientProvider 참고.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShoppingCategoryService {

    private final ShoppingKeywordRepository shoppingKeywordRepository;
    private final ShoppingProductRepository shoppingProductRepository;
    private final WeeklyFeaturedIngredientProvider weeklyFeaturedIngredientProvider;

    /**
     * 카테고리 4개 → 탭 → 탭별 상품(최대 10개)
     * 이번 주 재료와 같은 탭은 그 주에만 같은 카테고리의 예비로 바꾼다(같은 상품 중복 노출 방지).
     * 예비에 상품이 없거나, 예비가 없거나, 이번 주 재료 확인에 실패하면 바꾸지 않는다.
     */
    public ShoppingCategoryResponseDto getCategories() {
        // 1. 탭 전체 조회 (display_order 순, 카테고리는 섞여 있음)
        List<ShoppingKeyword> tabs = shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES);

        // 2. 이번 주 재료와 겹치는 탭, 그 카테고리의 예비 키워드
        Optional<ShoppingKeyword> overlappingTab = findOverlappingTab(tabs);
        List<ShoppingKeyword> reserves = findReserves(overlappingTab);

        // 3. 탭과 예비의 상품을 한 번에 조회해 키워드 id별로 묶기
        Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId =
                findProductsByKeywordId(concat(tabs, reserves));

        // 4. 바꿀 탭 id → 대신 보여줄 예비 (교체가 없으면 빈 맵)
        Map<Long, ShoppingKeyword> replacementByTabId =
                findReplacementByTabId(overlappingTab, reserves, productsByKeywordId);

        // 5. 정해진 카테고리 순서대로 응답 만들기
        return toResponse(tabs, replacementByTabId, productsByKeywordId);
    }

    // ---- 2. 이번 주 재료와 겹치는 탭, 예비 ----

    // 이번 주 재료와 같은 탭. 없으면 empty
    private Optional<ShoppingKeyword> findOverlappingTab(List<ShoppingKeyword> tabs) {
        Optional<Long> weeklyKeywordId = findThisWeekKeywordId();
        if (weeklyKeywordId.isEmpty()) {
            return Optional.empty();
        }

        for (ShoppingKeyword tab : tabs) {
            if (tab.getId().equals(weeklyKeywordId.get())) {
                return Optional.of(tab);
            }
        }
        return Optional.empty();
    }

    // 이번 주 재료의 키워드 id. 실패해도 예외 대신 empty(교체만 건너뜀)
    private Optional<Long> findThisWeekKeywordId() {
        Optional<WeeklyFeaturedIngredient> weekly;
        try {
            weekly = weeklyFeaturedIngredientProvider.getOrPickThisWeek();
        } catch (RuntimeException e) {
            log.warn("[장보기 카테고리] 이번 주 재료 확인 실패로 예비 교체 없이 응답", e);
            return Optional.empty();
        }
        if (weekly.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(weekly.get().getShoppingKeyword().getId());
    }

    // 겹치는 탭이 있을 때만 그 카테고리의 예비 조회
    private List<ShoppingKeyword> findReserves(Optional<ShoppingKeyword> overlappingTab) {
        if (overlappingTab.isEmpty()) {
            return List.of();
        }
        return shoppingKeywordRepository.findReservesByCategory(overlappingTab.get().getCategory());
    }

    // ---- 3. 상품 ----

    private static List<ShoppingKeyword> concat(List<ShoppingKeyword> tabs, List<ShoppingKeyword> reserves) {
        List<ShoppingKeyword> keywords = new ArrayList<>(tabs);
        keywords.addAll(reserves);
        return keywords;
    }

    // 키워드 id → 상품(display_order 순, 최대 10개). 상품 없는 키워드는 맵에 없음
    private Map<Long, List<ShoppingProductResponseDto>> findProductsByKeywordId(List<ShoppingKeyword> keywords) {
        // 빈 IN () 쿼리 방지
        if (keywords.isEmpty()) {
            return Map.of();
        }

        Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId = new HashMap<>();
        for (ShoppingProduct product : shoppingProductRepository.findAllByKeywordIdIn(toKeywordIds(keywords))) {
            // 프록시 id라 추가 쿼리 없음
            Long keywordId = product.getShoppingKeyword().getId();

            List<ShoppingProductResponseDto> products = productsByKeywordId.get(keywordId);
            if (products == null) {
                products = new ArrayList<>();
                productsByKeywordId.put(keywordId, products);
            }

            // display_order 순이므로 10개 이후는 버림
            if (products.size() < ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD) {
                products.add(ShoppingProductResponseDto.from(product));
            }
        }
        return productsByKeywordId;
    }

    private static List<Long> toKeywordIds(List<ShoppingKeyword> keywords) {
        List<Long> keywordIds = new ArrayList<>();
        for (ShoppingKeyword keyword : keywords) {
            keywordIds.add(keyword.getId());
        }
        return keywordIds;
    }

    // ---- 4. 교체 결정 ----

    // 겹치는 탭 id → 상품 있는 예비. 교체가 없으면 빈 맵
    private Map<Long, ShoppingKeyword> findReplacementByTabId(Optional<ShoppingKeyword> overlappingTab,
                                                              List<ShoppingKeyword> reserves,
                                                              Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        if (overlappingTab.isEmpty()) {
            return Map.of();
        }

        Optional<ShoppingKeyword> reserve = findReserveWithProducts(reserves, productsByKeywordId);
        if (reserve.isEmpty()) {
            return Map.of();
        }
        return Map.of(overlappingTab.get().getId(), reserve.get());
    }

    // 상품이 있는 첫 예비(id 순)
    private Optional<ShoppingKeyword> findReserveWithProducts(List<ShoppingKeyword> reserves,
                                                              Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        for (ShoppingKeyword reserve : reserves) {
            if (productsByKeywordId.containsKey(reserve.getId())) {
                return Optional.of(reserve);
            }
        }
        return Optional.empty();
    }

    // ---- 5. 응답 ----

    private ShoppingCategoryResponseDto toResponse(List<ShoppingKeyword> tabs,
                                                   Map<Long, ShoppingKeyword> replacementByTabId,
                                                   Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        List<CategorySection> sections = new ArrayList<>();
        for (Category category : ShoppingPolicy.CATEGORIES) {
            sections.add(toSection(category, tabs, replacementByTabId, productsByKeywordId));
        }

        return ShoppingCategoryResponseDto.builder()
                .categories(sections)
                .build();
    }

    // 카테고리 하나의 탭 목록. 교체할 탭은 같은 자리에 예비를 넣는다
    private CategorySection toSection(Category category, List<ShoppingKeyword> tabs,
                                      Map<Long, ShoppingKeyword> replacementByTabId,
                                      Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        List<KeywordTab> tabResponses = new ArrayList<>();
        for (ShoppingKeyword tab : tabs) {
            if (tab.getCategory() == category) {
                ShoppingKeyword shown = replacementByTabId.getOrDefault(tab.getId(), tab);
                tabResponses.add(toTab(shown, productsByKeywordId));
            }
        }

        return CategorySection.builder()
                .category(category)
                .displayName(category.getDisplayName())
                .tabs(tabResponses)
                .build();
    }

    // 상품 없는 탭도 빈 배열로 내려준다(감출지는 프론트가 정함)
    private KeywordTab toTab(ShoppingKeyword keyword, Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        return KeywordTab.builder()
                .keywordId(keyword.getId())
                .name(keyword.getDisplayName())
                .products(productsByKeywordId.getOrDefault(keyword.getId(), List.of()))
                .build();
    }
}
