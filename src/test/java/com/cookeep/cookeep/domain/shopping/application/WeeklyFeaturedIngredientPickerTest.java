package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.domain.shopping.dto.KeywordProductCount;
import com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WeeklyFeaturedIngredientPickerTest {

    private static final LocalDate THIS_WEEK = LocalDate.of(2026, 12, 21);

    private final WeeklyFeaturedIngredientPicker picker = new WeeklyFeaturedIngredientPicker();

    @RepeatedTest(20)
    @DisplayName("1순위: 상품이 10개인 후보가 있으면 그중에서만 뽑는다")
    void picksFullCandidateFirst() {
        List<KeywordProductCount> counts = List.of(
                candidate(1L, 10),     // 1순위
                candidate(2L, 12),     // 1순위 (10개 이상)
                candidate(3L, 3),      // 2순위
                nonCandidate(4L, 10)   // 3순위 (후보가 아니면 10개여도 1순위가 아님)
        );

        Optional<Long> picked = picker.pick(counts, List.of());

        assertThat(picked).isPresent();
        assertThat(picked.get()).isIn(1L, 2L);
    }

    @Test
    @DisplayName("2순위: 상품이 10개인 후보가 없으면 상품이 1개 이상인 후보에서 뽑는다")
    void picksPartialCandidateWhenNoFullCandidate() {
        List<KeywordProductCount> counts = List.of(
                candidate(3L, 3),
                nonCandidate(4L, 10)
        );

        assertThat(picker.pick(counts, List.of())).contains(3L);
    }

    @Test
    @DisplayName("3순위: 상품이 있는 후보가 없으면 후보가 아닌 재료(탭 전용·즉석·예비)에서 뽑는다")
    void picksNonCandidateWhenNoCandidateHasProducts() {
        List<KeywordProductCount> counts = List.of(
                nonCandidate(4L, 10)
        );

        assertThat(picker.pick(counts, List.of())).contains(4L);
    }

    @Test
    @DisplayName("4순위: 상품이 등록된 재료가 없으면 뽑지 않는다")
    void picksNothingWhenNoProducts() {
        assertThat(picker.pick(List.of(), List.of())).isEmpty();
    }

    @RepeatedTest(20)
    @DisplayName("같은 순위 안에서 최근 4주에 뽑힌 재료는 피한다")
    void avoidsRecentlyPicked() {
        List<KeywordProductCount> counts = List.of(
                candidate(1L, 10),
                candidate(2L, 10),
                candidate(3L, 10)
        );
        List<RecentWeeklyPick> recent = List.of(
                new RecentWeeklyPick(1L, THIS_WEEK.minusWeeks(1)),
                new RecentWeeklyPick(2L, THIS_WEEK.minusWeeks(4))
        );

        assertThat(picker.pick(counts, recent)).contains(3L);
    }

    @Test
    @DisplayName("같은 순위의 재료가 모두 최근에 뽑혔으면 다음 순위로 내려가지 않고 가장 오래전에 뽑힌 재료를 고른다")
    void picksOldestWhenAllRecentlyPicked() {
        List<KeywordProductCount> counts = List.of(
                candidate(1L, 10),
                candidate(2L, 10),
                candidate(3L, 3)   // 2순위: 최근에 안 뽑혔지만 내려가지 않는다
        );
        List<RecentWeeklyPick> recent = List.of(
                new RecentWeeklyPick(1L, THIS_WEEK.minusWeeks(3)),
                new RecentWeeklyPick(2L, THIS_WEEK.minusWeeks(1))
        );

        assertThat(picker.pick(counts, recent)).contains(1L);
    }

    @Test
    @DisplayName("최근에 여러 번 뽑힌 재료는 마지막으로 뽑힌 주를 기준으로 오래됨을 비교한다")
    void comparesByLastPickedWeek() {
        List<KeywordProductCount> counts = List.of(
                candidate(1L, 10),
                candidate(2L, 10)
        );
        // 1번은 4주 전과 1주 전에 뽑힘 → 마지막은 1주 전, 2번은 2주 전 → 2번이 더 오래됨
        List<RecentWeeklyPick> recent = List.of(
                new RecentWeeklyPick(1L, THIS_WEEK.minusWeeks(4)),
                new RecentWeeklyPick(2L, THIS_WEEK.minusWeeks(2)),
                new RecentWeeklyPick(1L, THIS_WEEK.minusWeeks(1))
        );

        assertThat(picker.pick(counts, recent)).contains(2L);
    }

    @Test
    @DisplayName("후보 2개가 모두 최근에 뽑혔어도 번갈아 나온다 (연속 반복 없음)")
    void alternatesWhenOnlyTwoCandidates() {
        List<KeywordProductCount> counts = List.of(
                candidate(1L, 10),
                candidate(2L, 10)
        );
        // 지난주 1번, 2주 전 2번 → 이번 주는 2번
        List<RecentWeeklyPick> recent = List.of(
                new RecentWeeklyPick(2L, THIS_WEEK.minusWeeks(2)),
                new RecentWeeklyPick(1L, THIS_WEEK.minusWeeks(1))
        );

        assertThat(picker.pick(counts, recent)).contains(2L);
    }

    private static KeywordProductCount candidate(Long keywordId, long productCount) {
        return new KeywordProductCount(keywordId, true, productCount);
    }

    private static KeywordProductCount nonCandidate(Long keywordId, long productCount) {
        return new KeywordProductCount(keywordId, false, productCount);
    }
}
