package com.cookeep.cookeep.api.controller;

import com.cookeep.cookeep.api.dto.request.*;
import com.cookeep.cookeep.api.dto.response.DislikeIngredientResponseDto;
import com.cookeep.cookeep.api.dto.response.ReauthenticationResponseDTO;
import com.cookeep.cookeep.api.dto.response.UserProfileResponseDTO;
import com.cookeep.cookeep.common.dto.DataResponse;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.config.ApiErrorCodeExamples;
import com.cookeep.cookeep.domain.user.application.UserInfoService;
import com.cookeep.cookeep.security.RefreshTokenCookieProvider;
import com.cookeep.cookeep.security.UserPrincipal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "회원 정보", description = "회원 정보 관리 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/users/me")
public class UserInfoController {

    private final UserInfoService userInfoService;
    private final RefreshTokenCookieProvider refreshTokenCookieProvider;

    // 회원정보 조회
    @Operation(summary = "회원정보 조회 API")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "요청 성공"),
        @ApiResponse(responseCode = "400", description = "요청 파라미터 오류"),
        @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음"),
        @ApiResponse(responseCode = "403", description = "접근 권한 없음")
    })
    @GetMapping("/profile")
    public ResponseEntity<DataResponse<UserProfileResponseDTO>> getMyProfile(
        @AuthenticationPrincipal UserPrincipal principal
    ) {
        Long userId = principal.userId();
        return ResponseEntity.ok(DataResponse.from(userInfoService.getMyProfile(userId)));
    }


    @Operation(summary = "닉네임 수정", description = "사용자의 닉네임을 수정합니다.")
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_NOT_FOUND,
            ErrorCode.DUPLICATE_NICKNAME,
            ErrorCode.INTERNAL_SERVER_ERROR
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "닉네임 수정 성공"),
            @ApiResponse(responseCode = "401", description = """
                인증 실패입니다. 다음 오류가 발생할 수 있습니다:
                - UNAUTHORIZED: 인증 정보가 없거나 유효하지 않습니다.
                """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
                리소스를 찾을 수 없습니다. 다음 오류가 발생할 수 있습니다:
                - USER_NOT_FOUND: 존재하지 않는 사용자입니다.
                """, content = @Content),
            @ApiResponse(responseCode = "409", description = """
                충돌이 발생했습니다. 다음 오류가 발생할 수 있습니다:
                - DUPLICATE_NICKNAME: 이미 사용 중인 닉네임입니다.
                """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
                서버 오류입니다. 다음 오류가 발생할 수 있습니다:
                - INTERNAL_SERVER_ERROR: 서버 내부 오류가 발생했습니다.
                """, content = @Content)
    })
    @PatchMapping("/nickname")
    public ResponseEntity<DataResponse<Void>> updateNickname(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @RequestBody @Valid NicknameUpdateRequestDto request
    ) {
        userInfoService.updateNickname(userId, request);

        return ResponseEntity.ok(DataResponse.ok());
    }


    // 비밀번호 확인
    @Operation(summary =  "비밀번호 확인 API")
    @ApiResponses(value = {
        @ApiResponse(
            responseCode = "200",
            description = "재인증 토큰 발급 성공",
            content = @Content(schema = @Schema(implementation = ReauthenticationResponseDTO.class))
        ),
        @ApiResponse(responseCode = "400", description = "요청 파라미터 오류(@Valid 검증 실패, 비밀번호 불일치)"),
        @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음"),
        @ApiResponse(responseCode = "403", description = "소셜 회원은 비밀번호 확인 불가"),
        @ApiResponse(responseCode = "423", description = "비밀번호 검증 시도 가능 횟수 초과"),
        @ApiResponse(responseCode = "503", description = "Redis 재인증 서비스 사용 불가")
    })
    @PostMapping("/password/verify")
    public ResponseEntity<DataResponse<ReauthenticationResponseDTO>> verifyMyPassword(
        @AuthenticationPrincipal UserPrincipal principal,
        @Valid @RequestBody VerifyPasswordRequestDTO verifyPasswordRequestDTO
    ) {
        Long userId = principal.userId();
        return ResponseEntity.ok(DataResponse.from(
            userInfoService.verifyMyPassword(userId, verifyPasswordRequestDTO)));
    }


    // 비밀번호 변경
    @Operation(summary = "비밀번호 변경 API")
    @ApiResponses(value = {
        @ApiResponse(
            responseCode = "200",
            description = "비밀번호 변경 및 Refresh Cookie 만료 성공",
            headers = @Header(
                name = HttpHeaders.SET_COOKIE,
                description = "만료된 Refresh Token Cookie",
                schema = @Schema(type = "string")
            )
        ),
        @ApiResponse(responseCode = "400", description = "요청 파라미터 오류(@Valid 검증 실패, 기존 비밀번호와 동일 등)"),
        @ApiResponse(responseCode = "401", description = "Access Token 또는 Reauth Token 누락·무효"),
        @ApiResponse(responseCode = "403", description = "소셜 회원은 비밀번호 변경 불가"),
        @ApiResponse(responseCode = "503", description = "Redis 재인증 또는 인증 세션 서비스 사용 불가")
    })
    @PatchMapping("/password")
    public ResponseEntity<DataResponse<Void>> updateMyPassword(
        @AuthenticationPrincipal UserPrincipal principal,
        @Parameter(description = "비밀번호 확인 API에서 발급한 일회용 토큰", required = true)
        @RequestHeader(value = "X-Reauth-Token", required = false) String reauthToken,
        @Valid @RequestBody UpdatePasswordRequestDTO updatePasswordRequestDTO
    ) {
        Long userId = principal.userId();
        userInfoService.updateMyPassword(userId, reauthToken, updatePasswordRequestDTO);
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, refreshTokenCookieProvider.delete().toString())
            .body(DataResponse.ok());
    }

    // 알림설정(PUSH 수신 동의) 변경
    @Operation(
        summary = "알림설정(PUSH 수신 동의) 변경 API",
        description = "정보성 푸시 알림 수신 여부를 변경합니다. OFF여도 알림함에는 알림이 적재됩니다."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "요청 성공"),
        @ApiResponse(responseCode = "400", description = "요청 파라미터 오류(@Valid 검증 실패 등)"),
        @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음")
    })
    @PatchMapping("/marketing-push")
    public ResponseEntity<DataResponse<Void>> updateMarketingPush(
        @AuthenticationPrincipal UserPrincipal principal,
        @Valid @RequestBody UpdateMarketingPushDTO updateMarketingPushDTO

    ) {
        Long userId = principal.userId();
        userInfoService.updateMarketingPush(userId, updateMarketingPushDTO);
        return ResponseEntity.ok(DataResponse.ok());
    }

    // 마케팅 정보 수신 동의 변경
    @Operation(
        summary = "마케팅 정보 수신 동의 변경 API",
        description = "마케팅성(광고성) 알림 수신 동의 여부를 변경합니다. 정보성 푸시 알림·알림함·팝업에는 영향을 주지 않습니다."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "요청 성공"),
        @ApiResponse(responseCode = "400", description = "요청 파라미터 오류(@Valid 검증 실패 등)"),
        @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음")
    })
    @PatchMapping("/marketing-consent")
    public ResponseEntity<DataResponse<Void>> updateMarketingConsent(
        @AuthenticationPrincipal UserPrincipal principal,
        @Valid @RequestBody UpdateMarketingConsentDto updateMarketingConsentDto
    ) {
        Long userId = principal.userId();
        userInfoService.updateMarketingConsent(userId, updateMarketingConsentDto);
        return ResponseEntity.ok(DataResponse.ok());
    }


    @Operation(summary = "비선호 식재료 목록 조회", description = "현재 유저의 비선호 식재료명 목록을 조회.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "조회 성공"),
            @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음"),
            @ApiResponse(responseCode = "404", description = "사용자를 찾을 수 없음")
    })
    @GetMapping("/dislike-ingredients")
    public ResponseEntity<DataResponse<DislikeIngredientResponseDto>> getDislikedIngredients(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        Long userId = principal.userId();
        return ResponseEntity.ok(DataResponse.from(userInfoService.getDislikedIngredients(userId)));
    }

    @Operation(summary = "비선호 식재료 수정", description = "현재 유저의 비선호 식재료 전체 목록을 교체. 빈 배열 전달 시 전체 삭제.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "수정 성공"),
            @ApiResponse(responseCode = "400", description = "요청 파라미터 오류"),
            @ApiResponse(responseCode = "401", description = "회원 인증 실패, AccessToken이 없거나 유효하지 않음"),
            @ApiResponse(responseCode = "404", description = "사용자를 찾을 수 없음")
    })
    @PutMapping("/dislike-ingredients")
    public ResponseEntity<DataResponse<Void>> updateDislikedIngredients(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody DislikeIngredientRequestDto requestDto
    ) {
        Long userId = principal.userId();
        userInfoService.updateDislikedIngredients(userId, requestDto);
        return ResponseEntity.ok(DataResponse.ok());
    }

    @Operation(summary = "프로필 이미지 수정", description = "프리셋 프로필 이미지 12종 중 하나로 프로필 이미지를 변경합니다.")
    @ApiErrorCodeExamples({
            ErrorCode.UNAUTHORIZED,
            ErrorCode.USER_NOT_FOUND,
            ErrorCode.INVALID_PROFILE_IMAGE_ID,
            ErrorCode.INTERNAL_SERVER_ERROR
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "프로필 이미지 수정 성공"),
            @ApiResponse(responseCode = "400", description = """
            요청이 잘못되었습니다.
            - INVALID_PROFILE_IMAGE_ID: 유효하지 않은 프로필 이미지 ID입니다.
            """, content = @Content),
            @ApiResponse(responseCode = "401", description = """
            인증 실패입니다.
            - UNAUTHORIZED: 인증에 실패했습니다.
            """, content = @Content),
            @ApiResponse(responseCode = "404", description = """
            리소스를 찾을 수 없습니다.
            - USER_NOT_FOUND: 존재하지 않는 사용자입니다.
            """, content = @Content),
            @ApiResponse(responseCode = "500", description = """
            서버 오류입니다.
            - INTERNAL_SERVER_ERROR: 서버 내부에서 에러가 발생하였습니다.
            """, content = @Content)
    })
    @PatchMapping("/profile-images")
    public ResponseEntity<DataResponse<Void>> updateProfileImage(
            @AuthenticationPrincipal(expression = "userId") Long userId,
            @Valid @RequestBody ProfileImageUpdateRequestDto request
    ) {
        userInfoService.updateProfileImage(userId, request);
        return ResponseEntity.ok(DataResponse.ok());
    }
}
