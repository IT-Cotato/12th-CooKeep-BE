package com.cookeep.cookeep.domain.shopping.entity;

import com.cookeep.cookeep.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 재료별 상품 (수동 배너 / API 상품 공용)
 * 한 키워드에는 한 종류(source)만 남는다: API 수집에 성공하면 그 키워드의 MANUAL 행을 지운다.
 */
@Entity
@Table(name = "shopping_products",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_shopping_products_keyword_source_order",
                columnNames = {"shopping_keyword_id", "source", "display_order"}
        ))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ShoppingProduct extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "shopping_product_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shopping_keyword_id", nullable = false)
    private ShoppingKeyword shoppingKeyword;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false)
    private ProductSource source;

    // 수동: alt / API: productName
    @Column(name = "product_name", nullable = false)
    private String productName;

    // 수동: img src / API: productImage
    @Column(name = "image_url", nullable = false, length = 500)
    private String imageUrl;

    // 수동: href / API: productUrl
    @Column(name = "link_url", nullable = false, length = 1000)
    private String linkUrl;

    // 수동: 등록 순서 / API: rank
    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    // API 전용 (수동은 NULL)
    @Column(name = "coupang_product_id")
    private Long coupangProductId;

    // API 전용 (수동은 NULL)
    @Column(name = "price")
    private Integer price;

    @Builder
    public ShoppingProduct(ShoppingKeyword shoppingKeyword, ProductSource source, String productName,
                           String imageUrl, String linkUrl, int displayOrder,
                           Long coupangProductId, Integer price) {
        this.shoppingKeyword = shoppingKeyword;
        this.source = source;
        this.productName = productName;
        this.imageUrl = imageUrl;
        this.linkUrl = linkUrl;
        this.displayOrder = displayOrder;
        this.coupangProductId = coupangProductId;
        this.price = price;
    }
}
