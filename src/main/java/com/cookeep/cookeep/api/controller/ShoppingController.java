package com.cookeep.cookeep.api.controller;

import com.cookeep.cookeep.api.dto.response.ShoppingBannerResponseDto;
import com.cookeep.cookeep.api.dto.response.ShoppingCategoryResponseDto;
import com.cookeep.cookeep.api.dto.response.WeeklyFeaturedIngredientResponseDto;
import com.cookeep.cookeep.common.dto.DataResponse;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.config.ApiErrorCodeExamples;
import com.cookeep.cookeep.domain.shopping.application.ShoppingBannerService;
import com.cookeep.cookeep.domain.shopping.application.ShoppingCategoryService;
import com.cookeep.cookeep.domain.shopping.application.ShoppingWeeklySectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "장보기", description = "쿠팡 파트너스 장보기 화면 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/shopping")
public class ShoppingController {

    private final ShoppingCategoryService shoppingCategoryService;
    private final ShoppingBannerService shoppingBannerService;
    private final ShoppingWeeklySectionService shoppingWeeklySectionService;

    @Operation(
            summary = "이번 주 재료 조회",
            description = "이번 주 재료(모든 사용자 공통, 매주 월요일 선정)와 그 상품(최대 10개)을 조회합니다. " +
                    "상품이 등록된 재료가 하나도 없으면 에러 대신 ingredient가 null, products가 빈 배열입니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.INTERNAL_SERVER_ERROR
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "이번 주 재료 조회 성공"),
            @ApiResponse(responseCode = "401", description = """
                    인증 실패입니다.
                    - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                    서버 오류입니다.
                    - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                    """, content = @Content)
    })
    @GetMapping("/weekly-ingredient")
    public ResponseEntity<DataResponse<WeeklyFeaturedIngredientResponseDto>> getWeeklyIngredient() {
        return ResponseEntity.ok(DataResponse.from(shoppingWeeklySectionService.getWeeklyIngredient()));
    }

    @Operation(
            summary = "카테고리 섹션 조회",
            description = "카테고리 4개(채소, 육류, 유제품/계란, 즉석/간편식)와 각 카테고리의 키워드 탭, " +
                    "탭별 상품(최대 10개)을 한 번에 조회합니다. 상품이 없는 탭은 products가 빈 배열입니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.INTERNAL_SERVER_ERROR
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "카테고리 섹션 조회 성공"),
            @ApiResponse(responseCode = "401", description = """
                    인증 실패입니다.
                    - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                    서버 오류입니다.
                    - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                    """, content = @Content)
    })
    @GetMapping("/categories")
    public ResponseEntity<DataResponse<ShoppingCategoryResponseDto>> getCategories() {
        return ResponseEntity.ok(DataResponse.from(shoppingCategoryService.getCategories()));
    }

    @Operation(
            summary = "1인분 장보기 배너 링크 조회",
            description = "배너 클릭 시 이동할 쿠팡 파트너스 링크(ex.'1인 요리' 검색 페이지)를 조회합니다. " +
                    "배너 UI(문구·이미지)는 프론트가 그리며, 화면의 배너 세 곳 모두 이 링크를 사용합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.SHOPPING_BANNER_NOT_FOUND,
            ErrorCode.INTERNAL_SERVER_ERROR
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "배너 링크 조회 성공"),
            @ApiResponse(responseCode = "401", description = """
                    인증 실패입니다.
                    - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                    배너 링크가 없습니다.
                    - SHOPPING_BANNER_NOT_FOUND: 등록된 장보기 배너 링크가 없습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                    서버 오류입니다.
                    - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                    """, content = @Content)
    })
    @GetMapping("/banner")
    public ResponseEntity<DataResponse<ShoppingBannerResponseDto>> getBanner() {
        return ResponseEntity.ok(DataResponse.from(shoppingBannerService.getBanner()));
    }
}
