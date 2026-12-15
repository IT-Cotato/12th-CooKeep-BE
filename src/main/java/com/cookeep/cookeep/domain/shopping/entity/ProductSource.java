package com.cookeep.cookeep.domain.shopping.entity;

// 상품 데이터 출처
public enum ProductSource {
    // 쿠팡 파트너스 블로그용 태그에서 뽑아 SQL로 등록한 배너 (이름·뱃지·버튼이 이미지에 구워져 있음)
    MANUAL,
    // 쿠팡 파트너스 Open API 검색 결과
    API
}
