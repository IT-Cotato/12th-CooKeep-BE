package com.cookeep.cookeep.api.dto.response;

import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

@Schema(
        name = "WeeklyFeaturedIngredientResponse",
        description = "이번 주 재료 섹션 응답 DTO"
)
@Getter
@Builder
@AllArgsConstructor
public class WeeklyFeaturedIngredientResponseDto {

    @Schema(description = "이번 주 월요일 (Asia/Seoul)", example = "2026-12-14",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDate weekStartDate;

    @Schema(description = "이번 주 재료. 상품이 등록된 재료가 하나도 없으면 null", nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Ingredient ingredient;

    @Schema(description = "이번 주 재료의 상품 목록 (최대 10개, 재료가 없으면 빈 배열)",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<ShoppingProductResponseDto> products;

    @Schema(name = "WeeklyFeaturedIngredient", description = "이번 주 재료")
    @Getter
    @Builder
    @AllArgsConstructor
    public static class Ingredient {

        @Schema(description = "키워드 ID", example = "41", requiredMode = Schema.RequiredMode.REQUIRED)
        private Long keywordId;

        @Schema(description = "재료 이름 (\"이번 주는 {name}을 활용해 볼까요?\")", example = "애호박",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private String name;

        public static Ingredient from(ShoppingKeyword keyword) {
            return Ingredient.builder()
                    .keywordId(keyword.getId())
                    .name(keyword.getDisplayName())
                    .build();
        }
    }

    // 이번 주 재료가 없을 때(에러 대신 빈 섹션)
    public static WeeklyFeaturedIngredientResponseDto empty(LocalDate weekStartDate) {
        return WeeklyFeaturedIngredientResponseDto.builder()
                .weekStartDate(weekStartDate)
                .ingredient(null)
                .products(List.of())
                .build();
    }
}
