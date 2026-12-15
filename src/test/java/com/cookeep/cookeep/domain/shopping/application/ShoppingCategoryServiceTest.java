package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto;
import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto.CategorySection;
import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto.KeywordTab;
import com.cookeep.cookeep.api.dto.response.ShoppingProductResponseDto;
import com.cookeep.cookeep.api.dto.response.ShoppingProductResponseDto.ProductDisplayType;
import com.cookeep.cookeep.domain.ingredient.common.domain.Category;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingKeywordRepository;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.entity.ProductSource;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ShoppingCategoryServiceTest {

    @InjectMocks
    private ShoppingCategoryService shoppingCategoryService;

    @Mock
    private ShoppingKeywordRepository shoppingKeywordRepository;

    @Mock
    private ShoppingProductRepository shoppingProductRepository;

    @Test
    @DisplayName("카테고리는 데이터 순서와 상관없이 채소 → 육류 → 유제품/계란 → 즉석/간편식 순서로 내려간다")
    void categoriesAreInFixedOrder() {
        // 쿼리 결과가 카테고리 순서와 다르게 섞여 와도 순서가 고정되는지 확인
        List<ShoppingKeyword> tabs = List.of(
                tab(4L, Category.READY_MEAL, 1, "즉석밥"),
                tab(3L, Category.DAIRY_EGG, 1, "계란"),
                tab(2L, Category.MEAT, 1, "삼겹살"),
                tab(1L, Category.VEGETABLE, 1, "콩나물")
        );
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES)).willReturn(tabs);
        given(shoppingProductRepository.findAllByKeywordIdIn(any())).willReturn(List.of());

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        assertThat(response.getCategories())
                .extracting(CategorySection::getCategory)
                .containsExactly(Category.VEGETABLE, Category.MEAT, Category.DAIRY_EGG, Category.READY_MEAL);
        assertThat(response.getCategories())
                .extracting(CategorySection::getDisplayName)
                .containsExactly("채소", "육류", "유제품/계란", "즉석/간편식");
    }

    @Test
    @DisplayName("카테고리 안 탭 순서는 조회 결과(display_order 순)를 그대로 따른다")
    void tabsKeepQueryOrder() {
        List<ShoppingKeyword> tabs = List.of(
                tab(1L, Category.VEGETABLE, 1, "콩나물"),
                tab(2L, Category.VEGETABLE, 2, "당근"),
                tab(3L, Category.VEGETABLE, 3, "양배추")
        );
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES)).willReturn(tabs);
        given(shoppingProductRepository.findAllByKeywordIdIn(any())).willReturn(List.of());

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        assertThat(section(response, Category.VEGETABLE).getTabs())
                .extracting(KeywordTab::getName)
                .containsExactly("콩나물", "당근", "양배추");
    }

    @Test
    @DisplayName("탭별 상품은 최대 10개까지만 순서대로 내려간다")
    void productsAreLimitedPerTab() {
        ShoppingKeyword cucumber = tab(1L, Category.VEGETABLE, 1, "오이");
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES)).willReturn(List.of(cucumber));

        List<ShoppingProduct> twelveProducts = new ArrayList<>();
        IntStream.rangeClosed(1, 12).forEach(order ->
                twelveProducts.add(product((long) order, cucumber, ProductSource.MANUAL, order)));
        given(shoppingProductRepository.findAllByKeywordIdIn(List.of(1L))).willReturn(twelveProducts);

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        List<ShoppingProductResponseDto> products = section(response, Category.VEGETABLE).getTabs().get(0).getProducts();
        assertThat(products).hasSize(ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD);
        assertThat(products).extracting(ShoppingProductResponseDto::getProductId)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
    }

    @Test
    @DisplayName("상품은 자기 키워드의 탭에만 들어가고, 상품이 없는 탭은 빈 배열이다")
    void productsAreGroupedByKeyword() {
        ShoppingKeyword cucumber = tab(1L, Category.VEGETABLE, 1, "오이");
        ShoppingKeyword carrot = tab(2L, Category.VEGETABLE, 2, "당근");
        ShoppingKeyword porkBelly = tab(3L, Category.MEAT, 1, "삼겹살");
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES))
                .willReturn(List.of(cucumber, carrot, porkBelly));
        given(shoppingProductRepository.findAllByKeywordIdIn(List.of(1L, 2L, 3L))).willReturn(List.of(
                product(10L, cucumber, ProductSource.MANUAL, 1),
                product(30L, porkBelly, ProductSource.MANUAL, 1),
                product(11L, cucumber, ProductSource.MANUAL, 2)
        ));

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        List<KeywordTab> vegetableTabs = section(response, Category.VEGETABLE).getTabs();
        assertThat(vegetableTabs.get(0).getProducts()).extracting(ShoppingProductResponseDto::getProductId)
                .containsExactly(10L, 11L);
        assertThat(vegetableTabs.get(1).getProducts()).isEmpty();
        assertThat(section(response, Category.MEAT).getTabs().get(0).getProducts())
                .extracting(ShoppingProductResponseDto::getProductId)
                .containsExactly(30L);
    }

    @Test
    @DisplayName("수동 상품은 BANNER(price null), API 상품은 PRODUCT(price 있음)로 내려간다")
    void productTypeFollowsSource() {
        ShoppingKeyword cucumber = tab(1L, Category.VEGETABLE, 1, "오이");
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES)).willReturn(List.of(cucumber));
        given(shoppingProductRepository.findAllByKeywordIdIn(List.of(1L))).willReturn(List.of(
                product(1L, cucumber, ProductSource.MANUAL, 1),
                product(2L, cucumber, ProductSource.API, 2)
        ));

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        List<ShoppingProductResponseDto> products = section(response, Category.VEGETABLE).getTabs().get(0).getProducts();
        assertThat(products.get(0).getType()).isEqualTo(ProductDisplayType.BANNER);
        assertThat(products.get(0).getPrice()).isNull();
        assertThat(products.get(1).getType()).isEqualTo(ProductDisplayType.PRODUCT);
        assertThat(products.get(1).getPrice()).isEqualTo(3000);
    }

    @Test
    @DisplayName("탭 데이터가 없으면 상품을 조회하지 않고, 카테고리 4개를 빈 탭 목록으로 내려준다")
    void emptyTabs() {
        given(shoppingKeywordRepository.findTabsByCategoryIn(ShoppingPolicy.CATEGORIES)).willReturn(List.of());

        ShoppingCategoryResponseDto response = shoppingCategoryService.getCategories();

        assertThat(response.getCategories()).hasSize(4);
        assertThat(response.getCategories()).allSatisfy(section -> assertThat(section.getTabs()).isEmpty());
        verify(shoppingProductRepository, never()).findAllByKeywordIdIn(any());
    }

    private static CategorySection section(ShoppingCategoryResponseDto response, Category category) {
        return response.getCategories().stream()
                .filter(section -> section.getCategory() == category)
                .findFirst()
                .orElseThrow();
    }

    private static ShoppingKeyword tab(Long id, Category category, int displayOrder, String name) {
        ShoppingKeyword keyword = ShoppingKeyword.builder()
                .displayName(name)
                .searchKeyword(name)
                .category(category)
                .displayOrder(displayOrder)
                .build();
        ReflectionTestUtils.setField(keyword, "id", id);
        return keyword;
    }

    private static ShoppingProduct product(Long id, ShoppingKeyword keyword, ProductSource source, int displayOrder) {
        boolean isApi = source == ProductSource.API;
        ShoppingProduct product = ShoppingProduct.builder()
                .shoppingKeyword(keyword)
                .source(source)
                .productName("상품" + id)
                .imageUrl("https://image.example/" + id + ".jpg")
                .linkUrl("https://link.coupang.com/a/" + id)
                .displayOrder(displayOrder)
                .coupangProductId(isApi ? 1000L + id : null)
                .price(isApi ? 3000 : null)
                .build();
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }
}
