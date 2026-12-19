package com.cookeep.cookeep.api.dto.response;

import com.cookeep.cookeep.domain.shopping.entity.ProductSource;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingProduct;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Schema(
        name = "ShoppingProductResponse",
        description = "장보기 상품 항목 (이번 주 재료·카테고리 탭 공통)"
)
@Getter
@Builder
@AllArgsConstructor
public class ShoppingProductResponseDto {

    @Schema(description = "상품 ID", example = "12", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long productId;

    @Schema(
            description = """
                    프론트가 그리는 방식
                    - BANNER: 이름·뱃지·버튼이 구워진 배너 이미지 한 장(120x240). 이미지만 그린다.
                    - PRODUCT: 상품 이미지 + 이름 + 가격을 그린다.
                    """,
            example = "BANNER",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    private ProductDisplayType type;

    @Schema(description = "상품명 (BANNER는 이미지 대체 텍스트로 사용)", example = "국내산 애호박, 1개입, 1개",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    @Schema(description = "이미지 URL", example = "https://image13.coupangcdn.com/image/affiliate/banner/...@2x.jpg",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String imageUrl;

    @Schema(description = "쿠팡 파트너스 링크", example = "https://link.coupang.com/a/hlit5TlQYK",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String linkUrl;

    @Schema(description = "가격(원). BANNER는 null", nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer price;

    public static ShoppingProductResponseDto from(ShoppingProduct product) {
        return ShoppingProductResponseDto.builder()
                .productId(product.getId())
                .type(ProductDisplayType.from(product.getSource()))
                .name(product.getProductName())
                .imageUrl(product.getImageUrl())
                .linkUrl(product.getLinkUrl())
                .price(product.getPrice())
                .build();
    }

    // 데이터 출처(source)를 그대로 노출하지 않고, 프론트가 그리는 방식으로 표현한다
    public enum ProductDisplayType {
        BANNER,
        PRODUCT;

        public static ProductDisplayType from(ProductSource source) {
            return switch (source) {
                case MANUAL -> BANNER;
                case API -> PRODUCT;
            };
        }
    }
}
