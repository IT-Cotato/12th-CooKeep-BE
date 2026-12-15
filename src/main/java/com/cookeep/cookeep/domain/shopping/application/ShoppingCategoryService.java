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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShoppingCategoryService {

    private final ShoppingKeywordRepository shoppingKeywordRepository;
    private final ShoppingProductRepository shoppingProductRepository;

    /**
     * 카테고리 4개 → 키워드 탭 → 탭별 상품(최대 10개)을 한 번에 조회한다.
     * 쿼리는 키워드 1번 + 상품 1번이다(N+1 없음).
     */
    public ShoppingCategoryResponseDto getCategories() {
        // 1. 탭 전체 조회 (display_order 순, 카테고리는 섞여 있음)
        List<ShoppingKeyword> tabs = shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES);

        // 2. 탭들의 상품을 한 번에 조회해 키워드 id별로 묶기
        Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId = findProductsByKeywordId(tabs);

        // 3. 정해진 카테고리 순서대로 카테고리 섹션 만들기
        List<CategorySection> sections = new ArrayList<>();
        for (Category category : ShoppingPolicy.CATEGORIES) {
            sections.add(toSection(category, tabs, productsByKeywordId));
        }

        return ShoppingCategoryResponseDto.builder()
                .categories(sections)
                .build();
    }

    // 카테고리 하나의 섹션. 전체 탭 중 그 카테고리의 탭만 골라 담는다
    // (탭이 없는 카테고리도 빈 tabs로 항상 내려간다)
    private CategorySection toSection(Category category, List<ShoppingKeyword> tabs,
                                      Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        List<KeywordTab> tabResponses = new ArrayList<>();
        for (ShoppingKeyword tab : tabs) {
            if (tab.getCategory() == category) {
                tabResponses.add(toTab(tab, productsByKeywordId));
            }
        }

        return CategorySection.builder()
                .category(category)
                .displayName(category.getDisplayName())
                .tabs(tabResponses)
                .build();
    }

    // 키워드 id → 그 키워드의 상품 목록(display_order 순, 최대 10개)
    private Map<Long, List<ShoppingProductResponseDto>> findProductsByKeywordId(List<ShoppingKeyword> keywords) {
        // 탭이 없으면 IN () 쿼리를 보내지 않는다
        if (keywords.isEmpty()) {
            return Map.of();
        }

        List<Long> keywordIds = new ArrayList<>();
        for (ShoppingKeyword keyword : keywords) {
            keywordIds.add(keyword.getId());
        }

        Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId = new HashMap<>();
        for (ShoppingProduct product : shoppingProductRepository.findAllByKeywordIdIn(keywordIds)) {
            // 프록시의 id만 꺼내므로 키워드 조회 쿼리가 추가로 나가지 않는다
            Long keywordId = product.getShoppingKeyword().getId();

            List<ShoppingProductResponseDto> products = productsByKeywordId.get(keywordId);
            if (products == null) {
                products = new ArrayList<>();
                productsByKeywordId.put(keywordId, products);
            }

            // 상품이 display_order 순으로 오므로, 이미 10개가 찼으면 나머지는 버린다
            if (products.size() < ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD) {
                products.add(ShoppingProductResponseDto.from(product));
            }
        }
        return productsByKeywordId;
    }

    // 상품이 없는 탭도 빈 배열로 내려준다(탭 구성은 고정, 감출지는 프론트가 정함)
    private KeywordTab toTab(ShoppingKeyword keyword, Map<Long, List<ShoppingProductResponseDto>> productsByKeywordId) {
        return KeywordTab.builder()
                .keywordId(keyword.getId())
                .name(keyword.getDisplayName())
                .products(productsByKeywordId.getOrDefault(keyword.getId(), List.of()))
                .build();
    }
}
