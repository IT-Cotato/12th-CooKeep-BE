package com.cookeep.cookeep.api.dto.response;

import com.cookeep.cookeep.domain.shopping.entity.ShoppingBanner;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Schema(
        name = "ShoppingBannerResponse",
        description = "1인분 장보기 배너 링크 응답 DTO (배너 UI는 프론트가 그림)"
)
@Getter
@Builder
@AllArgsConstructor
public class ShoppingBannerResponseDto {

    @Schema(description = "배너 클릭 시 이동할 쿠팡 파트너스 링크", example = "https://link.coupang.com/a/huYKvCnPJQ",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String linkUrl;

    public static ShoppingBannerResponseDto from(ShoppingBanner banner) {
        return ShoppingBannerResponseDto.builder()
                .linkUrl(banner.getLinkUrl())
                .build();
    }
}
