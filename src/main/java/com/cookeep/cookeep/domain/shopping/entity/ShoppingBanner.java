package com.cookeep.cookeep.domain.shopping.entity;

import com.cookeep.cookeep.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 1인분 장보기 배너 링크
 * 배너 UI는 프론트가 그리고, 서버는 클릭 시 이동할 링크만 내려준다.
 * 가장 최근 행 1개를 사용하며, 링크를 교체할 때는 새 행을 INSERT한다(이전 링크는 이력으로 남음).
 */
@Entity
@Table(name = "shopping_banners")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ShoppingBanner extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "shopping_banner_id")
    private Long id;

    // 쿠팡 파트너스 간편 링크 (link.coupang.com/a/...)
    @Column(name = "link_url", nullable = false, length = 1000)
    private String linkUrl;

    @Builder
    public ShoppingBanner(String linkUrl) {
        this.linkUrl = linkUrl;
    }
}
