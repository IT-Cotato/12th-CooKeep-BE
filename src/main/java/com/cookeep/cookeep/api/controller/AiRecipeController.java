package com.cookeep.cookeep.api.controller;

import com.cookeep.cookeep.api.dto.request.AiRecipeRetryDto;
import com.cookeep.cookeep.api.dto.request.AiSessionTitleUpdateRequestDto;
import com.cookeep.cookeep.api.dto.response.AiSessionDetailResponseDto;
import com.cookeep.cookeep.api.dto.response.AiSessionListResponseDto;
import com.cookeep.cookeep.common.dto.DataResponse;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.config.ApiErrorCodeExamples;
import com.cookeep.cookeep.domain.recipe.application.AiRecipeService;
import com.cookeep.cookeep.api.dto.response.AiRecipeAdoptResponseDto;
import com.cookeep.cookeep.api.dto.request.AiRecipeRequestDto;
import com.cookeep.cookeep.api.dto.response.AiRecipeResponseDto;
import com.cookeep.cookeep.domain.recipe.application.GenerationCancellationRegistry;
import com.cookeep.cookeep.security.JwtTokenProvider;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@Tag(
        name = "(MAIN05, 06, 07) AI 레시피",
        description = "AI를 이용한 레시피 생성/채택/조회 API"
)
@RestController
@RequestMapping("/api/users/me/ai/recipes")
@RequiredArgsConstructor
public class AiRecipeController {

    private final AiRecipeService aiRecipeService;
    private final GenerationCancellationRegistry cancellationRegistry;

    @Operation(
            summary = "(MAIN05-01)AI 레시피 생성",
            description = "유저의 식재료 및 조건을 기반으로 AI에게 레시피를 요청합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.AI_GENERATION_CANCELLED,
            ErrorCode.RECIPE_INGREDIENTS_REQUIRED,
            ErrorCode.INVALID_FEATURE,
            ErrorCode.INVALID_INGREDIENT_TYPE,
            ErrorCode.INGREDIENT_NOT_FOUND,
            ErrorCode.AI_SEARCH_FAILED,
            ErrorCode.AI_RESPONSE_PARSE_FAILED,
            ErrorCode.AI_RESPONSE_INVALID_FORMAT,
            ErrorCode.DISLIKED_INGREDIENT_INCLUDED,
            ErrorCode.INTERNAL_SERVER_ERROR,
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_SERVER_FAILED,
            ErrorCode.AI_PAYMENT_REQUIRED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = """
                AI 레시피 생성 성공
                - 레시피 생성 성공
                - AI_GENERATION_CANCELLED: 사용자의 요청에 의해 레시피 생성이 정상적으로 중단되었습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "400", description = """
                잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                - RECIPE_INGREDIENTS_REQUIRED: 레시피 생성을 위한 재료가 필요합니다.
                - INVALID_FEATURE: 유효하지 않은 요리 종류입니다.
                - INVALID_INGREDIENT_TYPE: 유효하지 않은 재료 타입입니다.
                """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
                인증 실패입니다.
                - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - INGREDIENT_NOT_FOUND: 유저가 보유한 재료를 찾을 수 없습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "429", description = """
                요청 횟수를 초과했습니다.
                - USER_RATE_LIMIT_EXCEEDED: 1분 내 AI 요청 횟수(3회)를 초과하였습니다.
                - AI_RATE_LIMIT_EXCEEDED: AI 서버 요청 횟수를 초과하였습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                - AI_SEARCH_FAILED: AI 요청 또는 저장 처리에 실패했습니다.
                - AI_RESPONSE_PARSE_FAILED: AI 응답 파싱에 실패했습니다.
                - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                - DISLIKED_INGREDIENT_INCLUDED: AI가 생성한 재료에 비선호 재료가 포함되었습니다.
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "503", description = """
                AI 서비스를 일시적으로 사용할 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SERVER_FAILED: AI 서비스가 일시적으로 불안정합니다. (타임아웃, AI 서버 오류, 네트워크 오류)
                - AI_PAYMENT_REQUIRED: AI 서비스를 일시적으로 사용할 수 없습니다. (AI 결제/크레딧 문제)
                """, content = @Content)
    })
    @PostMapping
    public ResponseEntity<AiRecipeResponseDto> generateRecipe(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Valid @RequestBody AiRecipeRequestDto request,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId
    ) {
        String effectiveRequestId = (requestId != null) ? requestId : UUID.randomUUID().toString();

        AiRecipeResponseDto response =
                aiRecipeService.generateRecipe(userId, request, effectiveRequestId);

        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "(MAIN05-02)AI 레시피 재요청",
            description = "기존 세션의 식재료 및 조건을 기반으로 AI에게 레시피를 재요청합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.AI_GENERATION_CANCELLED,
            ErrorCode.RECIPE_SESSIONID_REQUIRED,
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.SESSION_ALREADY_COMPLETED,
            ErrorCode.AI_RECIPE_CHANGE_LIMIT_EXCEEDED,
            ErrorCode.SESSION_FEATURE_NOT_FOUND,
            ErrorCode.SESSION_INGREDIENTS_NOT_FOUND,
            ErrorCode.RECIPE_TITLE_PARSE_FAILED,
            ErrorCode.AI_SEARCH_FAILED,
            ErrorCode.AI_RECIPE_TITLE_MISSING,
            ErrorCode.AI_RESPONSE_PARSE_FAILED,
            ErrorCode.AI_RESPONSE_INVALID_FORMAT,
            ErrorCode.DISLIKED_INGREDIENT_INCLUDED,
            ErrorCode.INTERNAL_SERVER_ERROR,
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_SERVER_FAILED,
            ErrorCode.AI_PAYMENT_REQUIRED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = """
                AI 레시피 재생성 성공
                - 레시피 생성 성공
                - AI_GENERATION_CANCELLED: 사용자의 요청에 의해 레시피 생성이 정상적으로 중단되었습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "400", description = """
                잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                - RECIPE_SESSIONID_REQUIRED: 레시피 요청에 필요한 값이 누락되었습니다.
                - SESSION_ALREADY_COMPLETED: 이미 완료된 세션입니다.
                - AI_RECIPE_CHANGE_LIMIT_EXCEEDED: 레시피 변경 횟수를 초과했습니다.
                - SESSION_FEATURE_NOT_FOUND: 세션의 요리 종류 정보를 찾을 수 없습니다.
                - SESSION_INGREDIENTS_NOT_FOUND: 세션의 재료 정보를 찾을 수 없습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
                인증 실패입니다.
                - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SESSION_NOT_FOUND: AI 레시피 세션을 찾을 수 없습니다.
                - AI_RECIPE_TITLE_MISSING: AI 응답에 레시피 제목이 존재하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "429", description = """
                요청 횟수를 초과했습니다.
                - USER_RATE_LIMIT_EXCEEDED: 1분 내 AI 요청 횟수(3회)를 초과하였습니다.
                - AI_RATE_LIMIT_EXCEEDED: AI 서버 요청 횟수를 초과하였습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                - AI_SEARCH_FAILED: AI 요청 또는 저장 처리에 실패했습니다.
                - AI_RESPONSE_PARSE_FAILED: AI 응답 파싱에 실패했습니다.
                - RECIPE_TITLE_PARSE_FAILED: 레시피 제목 파싱에 실패했습니다.
                - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                - DISLIKED_INGREDIENT_INCLUDED: AI가 생성한 재료에 비선호 재료가 포함되었습니다.
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "503", description = """
                AI 서비스를 일시적으로 사용할 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SERVER_FAILED: AI 서비스가 일시적으로 불안정합니다. (타임아웃, AI 서버 오류, 네트워크 오류)
                - AI_PAYMENT_REQUIRED: AI 서비스를 일시적으로 사용할 수 없습니다. (AI 결제/크레딧 문제)
                """, content = @Content)
    })
    @PostMapping("/retry")
    public ResponseEntity<AiRecipeResponseDto> regenerateRecipe(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Valid @RequestBody AiRecipeRetryDto request,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId
    ) {

        String effectiveRequestId = (requestId != null) ? requestId : UUID.randomUUID().toString();

        return ResponseEntity.ok(
                aiRecipeService.regenerateRecipe(userId, request.getSessionId(), effectiveRequestId)
        );
    }

    @Operation(
            summary = "(MAIN05-03)AI 레시피 채택",
            description = "생성된 AI 레시피 중 하나를 최종 레시피로 채택하고 세션을 완료 처리합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.SESSION_ALREADY_COMPLETED,
            ErrorCode.AI_RESPONSE_INVALID_FORMAT,
            ErrorCode.AI_RESPONSE_PARSE_FAILED,
            ErrorCode.AI_SEARCH_FAILED,
            ErrorCode.INTERNAL_SERVER_ERROR,
            ErrorCode.UNAUTHORIZED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "AI 레시피 채택 성공"),
            @ApiResponse(responseCode = "400", description = """
                    잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                    - SESSION_ALREADY_COMPLETED: 이미 완료된 세션입니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
                    인증 실패입니다.
                    - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                    리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                    - AI_SESSION_NOT_FOUND: AI 레시피 세션을 찾을 수 없습니다.
                    - USER_NOT_FOUND: 사용자를 찾을 수 없습니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                    서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                    - AI_SEARCH_FAILED: 레시피 저장 또는 처리에 실패했습니다.
                    - AI_RESPONSE_PARSE_FAILED: AI 응답 파싱에 실패했습니다.
                    - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                    - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                    """, content = @Content)
    })
    @PostMapping("/{sessionId}/complete")
    public ResponseEntity<AiRecipeAdoptResponseDto> adoptRecipe(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @PathVariable Long sessionId
    ) {

        AiRecipeAdoptResponseDto response =
                aiRecipeService.adoptRecipe(userId, sessionId);

        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "(MAIN06-1) AI 레시피 대화 세션 목록 조회",
            description = "사용자의 모든 AI 레시피 대화 세션 조회 (즐겨찾기 분리, 최신순 정렬)"
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED
    })
    @GetMapping("/sessions")
    public ResponseEntity<DataResponse<AiSessionListResponseDto>> getAllSessions(
            @AuthenticationPrincipal(expression = "userId") Long userId
    ) {

        AiSessionListResponseDto response = aiRecipeService.getAllSessions(userId);

        return ResponseEntity.ok(DataResponse.from(response));
    }

    @Operation(
            summary = "(MAIN06-2)AI 레시피 대화 세션 상세 조회",
            description = "특정 세션의 모든 대화 내역 조회 (AI 응답만)"
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.AI_SESSION_NOT_FOUND
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "세션 상세 조회 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content),
            @ApiResponse(responseCode = "404", description = "세션을 찾을 수 없음", content = @Content)
    })
    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<DataResponse<AiSessionDetailResponseDto>> getSessionDetail(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Parameter(description = "세션 ID", required = true)
            @PathVariable Long sessionId
    ) {

        AiSessionDetailResponseDto response = aiRecipeService.getSessionDetail(userId, sessionId);

        return ResponseEntity.ok(DataResponse.from(response));
    }

    @Operation(
            summary = "(MAIN06-3)AI 레시피 대화 세션 삭제",
            description = "특정 세션과 관련 메시지 모두 삭제"
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.AI_SESSION_FORBIDDEN,
            ErrorCode.RECIPE_DELETE_NOT_ALLOWED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "세션 삭제 성공"),
            @ApiResponse(responseCode = "400", description = "데이터무결성 예외(데일리레시피)", content = @Content),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content),
            @ApiResponse(responseCode = "403", description = "본인의 대화 세션이 아님", content = @Content),
            @ApiResponse(responseCode = "404", description = "세션을 찾을 수 없음", content = @Content)
    })
    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<DataResponse<Void>> deleteSession(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Parameter(description = "세션 ID", required = true)
            @PathVariable Long sessionId
    ) {

        aiRecipeService.deleteSession(userId, sessionId);

        return ResponseEntity.ok(DataResponse.ok());
    }

    @Operation(
            summary = "(MAIN07-1) AI 대화 세션 즐겨찾기 추가/삭제",
            description = "특정 세션의 즐겨찾기 상태를 변경합니다. (T -> F / F -> T)"
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.AI_SESSION_FORBIDDEN
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "즐겨찾기 상태 변경 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content),
            @ApiResponse(responseCode = "403", description = "본인의 대화 세션이 아님", content = @Content),
            @ApiResponse(responseCode = "404", description = "세션을 찾을 수 없음", content = @Content)
    })
    @PatchMapping("/sessions/{sessionId}")
    public ResponseEntity<DataResponse<Void>> toggleFavorite(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Parameter(description = "세션 ID", required = true)
            @PathVariable Long sessionId
    ) {

        aiRecipeService.toggleFavorite(userId, sessionId);

        return ResponseEntity.ok(DataResponse.ok());
    }

    @Operation(
            summary = "(MAIN07-2) AI 대화 세션 제목 수정",
            description = "특정 AI 대화 세션의 제목을 수정합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.AI_SESSION_FORBIDDEN,
            ErrorCode.TITLE_INVALID_VALUE,
            ErrorCode.TITLE_TOO_LONG
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "세션 제목 수정 성공"),
            @ApiResponse(responseCode = "400", description = """
                    잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                    - TITLE_INVALID_VALUE: 세션 제목을 입력해주세요. (빈제목 불가)
                    - TITLE_TOO_LONG: 세션 제목 최대 길이는 100자입니다.
                    """, content = @Content),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content),
            @ApiResponse(responseCode = "403", description = "본인의 대화 세션이 아님", content = @Content),
            @ApiResponse(responseCode = "404", description = "세션을 찾을 수 없음", content = @Content)
    })
    @PatchMapping("/sessions/title/{sessionId}")
    public ResponseEntity<DataResponse<Void>> updateSessionTitle(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @PathVariable Long sessionId,
            @Valid @RequestBody AiSessionTitleUpdateRequestDto request
    ) {

        aiRecipeService.updateSessionTitle(
                userId,
                sessionId,
                request.getTitle()
        );

        return ResponseEntity.ok(DataResponse.ok());
    }

    @Operation(
            summary = "(MAIN05-04) AI 랜덤 레시피 생성",
            description = "유저의 냉장고에 있는 전체 식재료를 기반으로 AI가 재료를 직접 선택하여 레시피를 생성합니다. (feature는 ANY로 고정)"
    )
    @ApiErrorCodeExamples({
            ErrorCode.AI_GENERATION_CANCELLED,
            ErrorCode.RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH,
            ErrorCode.INVALID_INGREDIENT_TYPE,
            ErrorCode.INGREDIENT_NOT_FOUND,
            ErrorCode.AI_RANDOM_SELECTION_INSUFFICIENT,
            ErrorCode.AI_RANDOM_INGREDIENT_MISMATCH,
            ErrorCode.DISLIKED_INGREDIENT_INCLUDED,
            ErrorCode.AI_RECIPE_TITLE_MISSING,
            ErrorCode.AI_SEARCH_FAILED,
            ErrorCode.AI_RESPONSE_PARSE_FAILED,
            ErrorCode.AI_RESPONSE_INVALID_FORMAT,
            ErrorCode.INTERNAL_SERVER_ERROR,
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_SERVER_FAILED,
            ErrorCode.AI_PAYMENT_REQUIRED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = """
                AI 랜덤 레시피 생성 성공
                - 레시피 생성 성공
                - AI_GENERATION_CANCELLED: 사용자의 요청에 의해 레시피 생성이 정상적으로 중단되었습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "400", description = """
                잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                - RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH: 랜덤 레시피 생성을 위해 재료가 최소 3개 이상 필요합니다.
                - INVALID_INGREDIENT_TYPE: 유효하지 않은 재료 타입입니다.
                """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
                인증 실패입니다.
                - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - INGREDIENT_NOT_FOUND: 유저가 보유한 재료를 찾을 수 없습니다.
                - AI_RECIPE_TITLE_MISSING: AI 응답에 레시피 제목이 존재하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "429", description = """
                요청 횟수를 초과했습니다.
                - USER_RATE_LIMIT_EXCEEDED: 1분 내 AI 요청 횟수(3회)를 초과하였습니다.
                - AI_RATE_LIMIT_EXCEEDED: AI 서버 요청 횟수를 초과하였습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                - AI_RANDOM_SELECTION_INSUFFICIENT: AI가 선택한 재료 개수가 최소 기준(3개) 미달입니다.
                - AI_RANDOM_INGREDIENT_MISMATCH: AI가 보유하지 않은 재료를 임의로 선택했습니다.
                - AI_SEARCH_FAILED: AI 요청 또는 저장 처리에 실패했습니다.
                - AI_RESPONSE_PARSE_FAILED: AI 응답 파싱에 실패했습니다.
                - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                - DISLIKED_INGREDIENT_INCLUDED: AI가 생성한 재료에 비선호 재료가 포함되었습니다.
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "503", description = """
                AI 서비스를 일시적으로 사용할 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SERVER_FAILED: AI 서비스가 일시적으로 불안정합니다. (타임아웃, AI 서버 오류, 네트워크 오류)
                - AI_PAYMENT_REQUIRED: AI 서비스를 일시적으로 사용할 수 없습니다. (AI 결제/크레딧 문제)
                """, content = @Content)
    })
    @PostMapping("/random")
    public ResponseEntity<AiRecipeResponseDto> generateRandomRecipe(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId
    ) {

        String effectiveRequestId = (requestId != null) ? requestId : UUID.randomUUID().toString();

        return ResponseEntity.ok(aiRecipeService.generateRandomRecipe(userId, effectiveRequestId));
    }

    @Operation(
            summary = "(MAIN05-05) AI 랜덤 레시피 재요청",
            description = "기존 랜덤 레시피 세션의 냉장고 식재료를 다시 조회하여 AI에게 새로운 랜덤 레시피를 재요청합니다. (최대 5회)"
    )
    @ApiErrorCodeExamples({
            ErrorCode.AI_GENERATION_CANCELLED,
            ErrorCode.RECIPE_SESSIONID_REQUIRED,
            ErrorCode.AI_SESSION_NOT_FOUND,
            ErrorCode.SESSION_ALREADY_COMPLETED,
            ErrorCode.AI_RECIPE_CHANGE_LIMIT_EXCEEDED,
            ErrorCode.RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH,
            ErrorCode.INVALID_INGREDIENT_TYPE,
            ErrorCode.INGREDIENT_NOT_FOUND,
            ErrorCode.RECIPE_TITLE_PARSE_FAILED,
            ErrorCode.AI_RANDOM_SELECTION_INSUFFICIENT,
            ErrorCode.AI_RANDOM_INGREDIENT_MISMATCH,
            ErrorCode.DISLIKED_INGREDIENT_INCLUDED,
            ErrorCode.AI_RECIPE_TITLE_MISSING,
            ErrorCode.AI_SEARCH_FAILED,
            ErrorCode.AI_RESPONSE_PARSE_FAILED,
            ErrorCode.AI_RESPONSE_INVALID_FORMAT,
            ErrorCode.INTERNAL_SERVER_ERROR,
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_RATE_LIMIT_EXCEEDED,
            ErrorCode.AI_RATE_LIMIT_EXCEEDED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = """
                AI 랜덤 레시피 재생성 성공
                - 레시피 생성 성공
                - AI_GENERATION_CANCELLED: 사용자의 요청에 의해 레시피 생성이 정상적으로 중단되었습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "400", description = """
                잘못된 요청입니다. 다음 오류가 발생할 수 있습니다:
                - RECIPE_SESSIONID_REQUIRED: 레시피 요청에 필요한 값이 누락되었습니다.
                - SESSION_ALREADY_COMPLETED: 이미 완료된 세션입니다.
                - AI_RECIPE_CHANGE_LIMIT_EXCEEDED: 레시피 변경 횟수를 초과했습니다. (5/5)
                - RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH: 랜덤 레시피 생성을 위해 재료가 최소 3개 이상 필요합니다.
                - INVALID_INGREDIENT_TYPE: 유효하지 않은 재료 타입입니다.
                """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
                인증 실패입니다.
                - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SESSION_NOT_FOUND: AI 레시피 세션을 찾을 수 없습니다.
                - INGREDIENT_NOT_FOUND: 유저가 보유한 재료를 찾을 수 없습니다.
                - AI_RECIPE_TITLE_MISSING: AI 응답에 레시피 제목이 존재하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "429", description = """
                요청 횟수를 초과했습니다.
                - USER_RATE_LIMIT_EXCEEDED: 1분 내 AI 요청 횟수(3회)를 초과하였습니다.
                - AI_RATE_LIMIT_EXCEEDED: AI 서버 요청 횟수를 초과하였습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                - RECIPE_TITLE_PARSE_FAILED: 레시피 제목 파싱에 실패했습니다.
                - AI_RANDOM_SELECTION_INSUFFICIENT: AI가 선택한 재료 개수가 최소 기준(3개) 미달입니다.
                - AI_RANDOM_INGREDIENT_MISMATCH: AI가 보유하지 않은 재료를 임의로 선택했습니다.
                - AI_SEARCH_FAILED: AI 요청 또는 저장 처리에 실패했습니다.
                - AI_RESPONSE_PARSE_FAILED: AI 응답 파싱에 실패했습니다.
                - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                - AI_RESPONSE_INVALID_FORMAT: AI 응답 형식이 올바르지 않습니다.
                - DISLIKED_INGREDIENT_INCLUDED: AI가 생성한 재료에 비선호 재료가 포함되었습니다.
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "503", description = """
                AI 서비스를 일시적으로 사용할 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - AI_SERVER_FAILED: AI 서비스가 일시적으로 불안정합니다. (타임아웃, AI 서버 오류, 네트워크 오류)
                - AI_PAYMENT_REQUIRED: AI 서비스를 일시적으로 사용할 수 없습니다. (AI 결제/크레딧 문제)
                """, content = @Content)
    })
    @PostMapping("/random/retry")
    public ResponseEntity<AiRecipeResponseDto> regenerateRandomRecipe(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Valid @RequestBody AiRecipeRetryDto request,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId
    ) {

        String effectiveRequestId = (requestId != null) ? requestId : UUID.randomUUID().toString();

        return ResponseEntity.ok(aiRecipeService.regenerateRandomRecipe(userId, request.getSessionId(), effectiveRequestId));
    }

    @Operation(
            summary = "(MAIN05-06) AI 레시피 생성 취소",
            description = "진행 중인 레시피 생성(일반/랜덤, 신규/재요청 공통)을 즉시 중단합니다."
    )
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "성공"),
            @ApiResponse(responseCode = "401", description = """
            인증 실패입니다.
            - UNAUTHORIZED: 인증에 실패했습니다.
            """, content = @Content)
    })
    @PostMapping("/cancel/{requestId}")
    public ResponseEntity<DataResponse<Void>> cancelGeneration(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @PathVariable String requestId
    ) {
        cancellationRegistry.cancel(requestId, userId);
        return ResponseEntity.ok(DataResponse.ok());
    }
}
