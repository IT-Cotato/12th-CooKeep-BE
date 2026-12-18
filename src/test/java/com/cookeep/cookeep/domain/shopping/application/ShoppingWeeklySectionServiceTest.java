package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingProductResponseDto;
import com.cookeep.cookeep.api.dto.response.WeeklyFeaturedIngredientResponseDto;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.entity.ProductSource;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ShoppingWeeklySectionServiceTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 12, 14);

    @InjectMocks
    private ShoppingWeeklySectionService service;

    @Mock
    private WeeklyFeaturedIngredientProvider weeklyFeaturedIngredientProvider;

    @Mock
    private ShoppingProductRepository shoppingProductRepository;

    @Test
    @DisplayName("이번 주 재료와 그 상품을 최대 10개까지 순서대로 내려준다")
    void returnsIngredientAndProducts() {
        ShoppingKeyword zucchini = keyword(41L, "애호박");
        given(weeklyFeaturedIngredientProvider.currentWeekStart()).willReturn(WEEK_START);
        given(weeklyFeaturedIngredientProvider.getOrPick(WEEK_START)).willReturn(Optional.of(weekly(zucchini)));

        List<ShoppingProduct> twelveProducts = new ArrayList<>();
        for (int order = 1; order <= 12; order++) {
            twelveProducts.add(product((long) order, zucchini, order));
        }
        given(shoppingProductRepository.findAllByKeywordIdIn(List.of(41L))).willReturn(twelveProducts);

        WeeklyFeaturedIngredientResponseDto response = service.getWeeklyIngredient();

        assertThat(response.getWeekStartDate()).isEqualTo(WEEK_START);
        assertThat(response.getIngredient().getKeywordId()).isEqualTo(41L);
        assertThat(response.getIngredient().getName()).isEqualTo("애호박");
        assertThat(response.getProducts()).extracting(ShoppingProductResponseDto::getProductId)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
    }

    @Test
    @DisplayName("상품이 등록된 재료가 없어 이번 주 재료가 없으면 에러 없이 빈 섹션으로 응답한다")
    void returnsEmptyWhenNoIngredient() {
        given(weeklyFeaturedIngredientProvider.currentWeekStart()).willReturn(WEEK_START);
        given(weeklyFeaturedIngredientProvider.getOrPick(WEEK_START)).willReturn(Optional.empty());

        WeeklyFeaturedIngredientResponseDto response = service.getWeeklyIngredient();

        assertThat(response.getWeekStartDate()).isEqualTo(WEEK_START);
        assertThat(response.getIngredient()).isNull();
        assertThat(response.getProducts()).isEmpty();
        verify(shoppingProductRepository, never()).findAllByKeywordIdIn(any());
    }

    @Test
    @DisplayName("DB 장애 같은 예외는 잡지 않고 그대로 던진다(500으로 드러냄)")
    void propagatesUnexpectedErrors() {
        given(weeklyFeaturedIngredientProvider.currentWeekStart()).willReturn(WEEK_START);
        given(weeklyFeaturedIngredientProvider.getOrPick(WEEK_START))
                .willThrow(new DataAccessResourceFailureException("DB 장애"));

        assertThatThrownBy(() -> service.getWeeklyIngredient())
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    private static ShoppingKeyword keyword(Long id, String name) {
        ShoppingKeyword keyword = ShoppingKeyword.builder()
                .displayName(name)
                .searchKeyword(name)
                .weeklyCandidate(true)
                .build();
        ReflectionTestUtils.setField(keyword, "id", id);
        return keyword;
    }

    private static WeeklyFeaturedIngredient weekly(ShoppingKeyword keyword) {
        return WeeklyFeaturedIngredient.builder()
                .weekStartDate(WEEK_START)
                .shoppingKeyword(keyword)
                .build();
    }

    private static ShoppingProduct product(Long id, ShoppingKeyword keyword, int displayOrder) {
        ShoppingProduct product = ShoppingProduct.builder()
                .shoppingKeyword(keyword)
                .source(ProductSource.MANUAL)
                .productName("상품" + id)
                .imageUrl("https://image.example/" + id + ".jpg")
                .linkUrl("https://link.coupang.com/a/" + id)
                .displayOrder(displayOrder)
                .build();
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }
}
