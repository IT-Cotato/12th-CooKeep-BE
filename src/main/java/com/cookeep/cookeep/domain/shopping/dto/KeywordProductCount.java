package com.cookeep.cookeep.domain.shopping.dto;

/**
 * 키워드별 등록 상품 수 (이번 주 재료 선정용 집계 결과)
 * 상품이 하나도 없는 키워드는 집계 결과에 나오지 않는다.
 */
public record KeywordProductCount(
        Long keywordId,
        boolean weeklyCandidate,
        long productCount
) {
}
