package com.cookeep.cookeep.api.dto.response;

import com.cookeep.cookeep.domain.ingredient.common.domain.Category;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Schema(
        name = "ShoppingCategoryResponse",
        description = "장보기 카테고리 섹션 응답 DTO"
)
@Getter
@Builder
@AllArgsConstructor
public class ShoppingCategoryResponseDto {

    @Schema(description = "카테고리 목록 (채소 → 육류 → 유제품/계란 → 즉석/간편식 순서 고정)",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<CategorySection> categories;

    @Schema(name = "ShoppingCategorySection", description = "카테고리와 그 아래 키워드 탭 목록")
    @Getter
    @Builder
    @AllArgsConstructor
    public static class CategorySection {

        @Schema(description = "카테고리", example = "VEGETABLE", requiredMode = Schema.RequiredMode.REQUIRED)
        private Category category;

        @Schema(description = "카테고리 표시 이름", example = "채소", requiredMode = Schema.RequiredMode.REQUIRED)
        private String displayName;

        @Schema(description = "키워드 탭 목록 (탭 순서대로)", requiredMode = Schema.RequiredMode.REQUIRED)
        private List<KeywordTab> tabs;
    }

    @Schema(name = "ShoppingKeywordTab", description = "키워드 탭과 탭별 상품")
    @Getter
    @Builder
    @AllArgsConstructor
    public static class KeywordTab {

        @Schema(description = "키워드 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        private Long keywordId;

        @Schema(description = "탭 이름", example = "콩나물", requiredMode = Schema.RequiredMode.REQUIRED)
        private String name;

        @Schema(description = "상품 목록 (최대 10개, 없으면 빈 배열)", requiredMode = Schema.RequiredMode.REQUIRED)
        private List<ShoppingProductResponseDto> products;
    }
}
