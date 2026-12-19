package com.cookeep.cookeep.domain.shopping.dto;

import java.time.LocalDate;

/**
 * 최근 몇 주 동안 이번 주 재료로 뽑힌 기록 (어느 주에 어떤 키워드가 뽑혔는지)
 */
public record RecentWeeklyPick(
        Long keywordId,
        LocalDate weekStartDate
) {
}
