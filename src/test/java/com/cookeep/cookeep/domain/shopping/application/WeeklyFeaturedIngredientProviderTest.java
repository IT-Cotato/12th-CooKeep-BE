package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.domain.shopping.dao.ShoppingKeywordRepository;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.dao.WeeklyFeaturedIngredientRepository;
import com.cookeep.cookeep.domain.shopping.dto.KeywordProductCount;
import com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class WeeklyFeaturedIngredientProviderTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 12, 21);

    @InjectMocks
    private WeeklyFeaturedIngredientProvider provider;

    @Mock
    private WeeklyFeaturedIngredientRepository weeklyFeaturedIngredientRepository;

    @Mock
    private ShoppingProductRepository shoppingProductRepository;

    @Mock
    private ShoppingKeywordRepository shoppingKeywordRepository;

    @Mock
    private WeeklyFeaturedIngredientPicker picker;

    @Test
    @DisplayName("그 주의 재료가 이미 있으면 다시 뽑지 않고 그대로 반환한다")
    void returnsExistingWithoutPicking() {
        WeeklyFeaturedIngredient existing = weekly(WEEK_START, keyword(1L, "애호박"));
        given(weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(WEEK_START))
                .willReturn(Optional.of(existing));

        Optional<WeeklyFeaturedIngredient> result = provider.getOrPick(WEEK_START);

        assertThat(result).containsSame(existing);
        verifyNoInteractions(picker, shoppingProductRepository, shoppingKeywordRepository);
        verify(weeklyFeaturedIngredientRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("그 주의 재료가 없으면 직전 4주 기록을 넘겨 뽑고 저장한다")
    void picksAndSavesWhenAbsent() {
        ShoppingKeyword keyword = keyword(1L, "애호박");
        List<KeywordProductCount> counts = List.of(new KeywordProductCount(1L, true, 10));
        List<RecentWeeklyPick> recent = List.of(new RecentWeeklyPick(2L, WEEK_START.minusWeeks(1)));

        given(weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(WEEK_START))
                .willReturn(Optional.empty());
        given(shoppingProductRepository.countProductsByKeyword()).willReturn(counts);
        // 이번 주는 빼고 직전 4주: 11-23 이상 12-21 미만
        given(weeklyFeaturedIngredientRepository.findPicksBetween(LocalDate.of(2026, 11, 23), WEEK_START))
                .willReturn(recent);
        given(picker.pick(counts, recent)).willReturn(Optional.of(1L));
        given(shoppingKeywordRepository.findById(1L)).willReturn(Optional.of(keyword));
        given(weeklyFeaturedIngredientRepository.saveAndFlush(any()))
                .willAnswer(invocation -> invocation.getArgument(0));

        Optional<WeeklyFeaturedIngredient> result = provider.getOrPick(WEEK_START);

        ArgumentCaptor<WeeklyFeaturedIngredient> captor = ArgumentCaptor.forClass(WeeklyFeaturedIngredient.class);
        verify(weeklyFeaturedIngredientRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getWeekStartDate()).isEqualTo(WEEK_START);
        assertThat(captor.getValue().getShoppingKeyword()).isSameAs(keyword);
        assertThat(result).containsSame(captor.getValue());
    }

    @Test
    @DisplayName("다른 요청이 먼저 저장해 UNIQUE 충돌이 나면 저장된 재료를 다시 읽어 반환한다")
    void rereadsWhenAnotherRequestSavedFirst() {
        WeeklyFeaturedIngredient savedByOther = weekly(WEEK_START, keyword(2L, "삼겹살"));
        given(weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(WEEK_START))
                .willReturn(Optional.empty())           // 처음 조회: 없음
                .willReturn(Optional.of(savedByOther)); // 충돌 후 다시 조회: 다른 요청이 저장한 행
        given(shoppingProductRepository.countProductsByKeyword())
                .willReturn(List.of(new KeywordProductCount(1L, true, 10)));
        given(weeklyFeaturedIngredientRepository.findPicksBetween(any(), any())).willReturn(List.of());
        given(picker.pick(any(), any())).willReturn(Optional.of(1L));
        given(shoppingKeywordRepository.findById(1L)).willReturn(Optional.of(keyword(1L, "애호박")));
        given(weeklyFeaturedIngredientRepository.saveAndFlush(any()))
                .willThrow(new DataIntegrityViolationException("Duplicate entry"));

        Optional<WeeklyFeaturedIngredient> result = provider.getOrPick(WEEK_START);

        assertThat(result).containsSame(savedByOther);
    }

    @Test
    @DisplayName("상품이 등록된 재료가 없으면 저장하지 않고 빈 결과를 반환한다 (다음 조회 때 다시 시도)")
    void returnsEmptyWithoutSavingWhenNothingToPick() {
        given(weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(WEEK_START))
                .willReturn(Optional.empty());
        given(shoppingProductRepository.countProductsByKeyword()).willReturn(List.of());
        given(weeklyFeaturedIngredientRepository.findPicksBetween(any(), any())).willReturn(List.of());
        given(picker.pick(List.of(), List.of())).willReturn(Optional.empty());

        Optional<WeeklyFeaturedIngredient> result = provider.getOrPick(WEEK_START);

        assertThat(result).isEmpty();
        verify(weeklyFeaturedIngredientRepository, never()).saveAndFlush(any());
        verifyNoInteractions(shoppingKeywordRepository);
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

    private static WeeklyFeaturedIngredient weekly(LocalDate weekStart, ShoppingKeyword keyword) {
        return WeeklyFeaturedIngredient.builder()
                .weekStartDate(weekStart)
                .shoppingKeyword(keyword)
                .build();
    }
}
