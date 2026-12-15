package com.cookeep.cookeep.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.cookeep.cookeep.api.dto.request.UpdateMarketingConsentDto;
import com.cookeep.cookeep.common.dto.DataResponse;
import com.cookeep.cookeep.domain.user.application.UserInfoService;
import com.cookeep.cookeep.security.RefreshTokenCookieProvider;
import com.cookeep.cookeep.security.UserPrincipal;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

@ExtendWith(MockitoExtension.class)
class UserInfoNotificationSettingControllerTest {

	@Mock
	private UserInfoService userInfoService;

	private UserInfoController controller;

	@BeforeEach
	void setUp() {
		controller = new UserInfoController(
			userInfoService,
			new RefreshTokenCookieProvider(true, "Lax")
		);
	}

	@Test
	@DisplayName("PATCH /marketing-consent는 로그인 유저 ID와 요청 값을 서비스에 전달하고 200을 반환한다")
	void updateMarketingConsent_서비스위임() {
		UpdateMarketingConsentDto request = new UpdateMarketingConsentDto(true);

		ResponseEntity<DataResponse<Void>> response =
			controller.updateMarketingConsent(new UserPrincipal(1L), request);

		verify(userInfoService).updateMarketingConsent(1L, request);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	@DisplayName("마케팅 정보 수신 동의 요청 값이 null이면 검증에 실패한다")
	void updateMarketingConsent_null_검증실패() {
		try (var factory = Validation.buildDefaultValidatorFactory()) {
			Validator validator = factory.getValidator();

			Set<ConstraintViolation<UpdateMarketingConsentDto>> violations =
				validator.validate(new UpdateMarketingConsentDto(null));

			assertThat(violations).hasSize(1);
			assertThat(violations.iterator().next().getMessage())
				.isEqualTo("마케팅 정보 수신 동의 여부는 필수 입력 값입니다.");
		}
	}
}
