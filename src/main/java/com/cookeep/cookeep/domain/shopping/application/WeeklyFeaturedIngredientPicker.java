package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.domain.shopping.dto.KeywordProductCount;
import com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 이번 주 재료 선정 규칙 (D4). DB를 쓰지 않고 주어진 집계 결과만으로 고른다.
 *
 * 후보 우선순위 (위 순위에 후보가 없을 때만 아래로 내려간다)
 * 1. 이번 주 재료 후보(62개)이고 상품이 10개 이상
 * 2. 이번 주 재료 후보이고 상품이 1개 이상 (경고 로그)
 * 3. 후보가 아니어도 상품이 1개 이상 - 탭 전용, 즉석·간편식, 예비 키워드 포함 (에러 로그)
 * 4. 상품이 하나도 없음 → 고르지 않는다
 *
 * 같은 순위 안에서는
 * - 최근 N주에 뽑히지 않은 재료 중 랜덤
 * - 모두 최근에 뽑혔으면 가장 오래전에 뽑힌 재료 (같은 재료가 연속으로 나오지 않게)
 */
@Slf4j
@Component
public class WeeklyFeaturedIngredientPicker {

    /**
     * @param productCounts 키워드별 상품 수 (상품이 있는 키워드만)
     * @param recentPicks   최근 N주에 뽑힌 기록
     * @return 뽑힌 키워드 id. 상품이 있는 키워드가 없으면 empty
     */
    public Optional<Long> pick(List<KeywordProductCount> productCounts, List<RecentWeeklyPick> recentPicks) {
        Map<Long, LocalDate> lastPickedWeekByKeywordId = toLastPickedWeek(recentPicks);

        List<Long> priority1 = new ArrayList<>(); // 후보 + 상품 10개 이상
        List<Long> priority2 = new ArrayList<>(); // 후보 + 상품 1~9개
        List<Long> priority3 = new ArrayList<>(); // 후보 아님 + 상품 1개 이상
        for (KeywordProductCount count : productCounts) {
            if (count.productCount() <= 0) {
                continue;
            }
            if (!count.weeklyCandidate()) {
                priority3.add(count.keywordId());
            } else if (count.productCount() >= ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD) {
                priority1.add(count.keywordId());
            } else {
                priority2.add(count.keywordId());
            }
        }

        // 1순위
        if (!priority1.isEmpty()) {
            return Optional.of(pickAvoidingRecent(priority1, lastPickedWeekByKeywordId));
        }

        // 2순위
        if (!priority2.isEmpty()) {
            Long picked = pickAvoidingRecent(priority2, lastPickedWeekByKeywordId);
            log.warn("[이번 주 재료] 상품이 {}개인 후보가 없어 상품이 부족한 후보에서 뽑음. keywordId={}",
                    ShoppingPolicy.MAX_PRODUCTS_PER_KEYWORD, picked);
            return Optional.of(picked);
        }

        // 3순위
        if (!priority3.isEmpty()) {
            Long picked = pickAvoidingRecent(priority3, lastPickedWeekByKeywordId);
            log.error("[이번 주 재료] 상품이 있는 후보가 없어 후보가 아닌 재료에서 뽑음. keywordId={}", picked);
            return Optional.of(picked);
        }

        // 4순위: 상품이 하나도 없음 (로그는 호출하는 쪽에서 주차와 함께 남긴다)
        return Optional.empty();
    }

    // 키워드 id → 최근 N주 안에서 가장 마지막으로 뽑힌 주
    private Map<Long, LocalDate> toLastPickedWeek(List<RecentWeeklyPick> recentPicks) {
        Map<Long, LocalDate> lastPickedWeekByKeywordId = new HashMap<>();
        for (RecentWeeklyPick recentPick : recentPicks) {
            LocalDate saved = lastPickedWeekByKeywordId.get(recentPick.keywordId());
            if (saved == null || recentPick.weekStartDate().isAfter(saved)) {
                lastPickedWeekByKeywordId.put(recentPick.keywordId(), recentPick.weekStartDate());
            }
        }
        return lastPickedWeekByKeywordId;
    }

    // 같은 순위 안에서 고르기
    private Long pickAvoidingRecent(List<Long> keywordIds, Map<Long, LocalDate> lastPickedWeekByKeywordId) {
        // 1. 최근 N주에 뽑히지 않은 재료가 있으면 그중 랜덤
        List<Long> notRecent = new ArrayList<>();
        for (Long keywordId : keywordIds) {
            if (!lastPickedWeekByKeywordId.containsKey(keywordId)) {
                notRecent.add(keywordId);
            }
        }
        if (!notRecent.isEmpty()) {
            return notRecent.get(ThreadLocalRandom.current().nextInt(notRecent.size()));
        }

        // 2. 모두 최근에 뽑혔으면 가장 오래전에 뽑힌 재료
        Long oldest = keywordIds.get(0);
        for (Long keywordId : keywordIds) {
            if (lastPickedWeekByKeywordId.get(keywordId).isBefore(lastPickedWeekByKeywordId.get(oldest))) {
                oldest = keywordId;
            }
        }
        return oldest;
    }
}
