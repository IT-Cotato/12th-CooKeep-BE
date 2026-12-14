package com.cookeep.cookeep.domain.notification.application;

import com.cookeep.cookeep.common.exception.AppException;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.domain.ingredient.useringredient.dao.UserIngredientRepository;
import com.cookeep.cookeep.domain.notification.dto.PushNotificationEligibilityResponseDto;
import com.cookeep.cookeep.domain.user.application.UserReader;
import com.cookeep.cookeep.domain.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PopupNotificationEligibilityServiceTest {

    @InjectMocks
    private PopupNotificationEligibilityService popupNotificationEligibilityService;

    @Mock
    private UserIngredientRepository userIngredientRepository;

    @Mock
    private UserReader userReader;

    private static final Long USER_ID = 1L;

    @ParameterizedTest(name = "마수동={0}, 푸시={1}, D-0 재료 있음 → eligible=true")
    @CsvSource(value = {
            "true,  true",
            "true,  false",
            "false, true",
            "false, false",
            "null,  null"
    }, nullValues = "null")
    @DisplayName("D-0 재료가 있으면 마케팅 수신동의·푸시 설정과 관계없이 eligible=true를 반환한다")
    void 동의여부와_무관하게_eligible(Boolean marketingConsent, Boolean marketingPush) {
        User user = mock(User.class);
        given(user.getMarketingConsent()).willReturn(marketingConsent);
        given(user.getMarketingPush()).willReturn(marketingPush);
        given(userReader.readById(USER_ID)).willReturn(user);
        given(userIngredientRepository.existsByUserIdAndExpirationDate(eq(USER_ID), any(LocalDate.class)))
                .willReturn(true);

        PushNotificationEligibilityResponseDto result = popupNotificationEligibilityService.checkEligibility(USER_ID);

        assertThat(result.getEligible()).isTrue();
    }

    @Test
    @DisplayName("D-0 재료가 없으면 eligible=false를 반환한다")
    void D0재료없음_notEligible() {
        User user = mock(User.class);
        given(user.getMarketingConsent()).willReturn(true);
        given(user.getMarketingPush()).willReturn(true);
        given(userReader.readById(USER_ID)).willReturn(user);
        given(userIngredientRepository.existsByUserIdAndExpirationDate(eq(USER_ID), any(LocalDate.class)))
                .willReturn(false);

        PushNotificationEligibilityResponseDto result = popupNotificationEligibilityService.checkEligibility(USER_ID);

        assertThat(result.getEligible()).isFalse();
    }

    @Test
    @DisplayName("오늘 날짜 기준으로 D-0 재료를 조회한다")
    void 오늘날짜로_조회() {
        given(userReader.readById(USER_ID)).willReturn(mock(User.class));
        given(userIngredientRepository.existsByUserIdAndExpirationDate(USER_ID, LocalDate.now()))
                .willReturn(true);

        PushNotificationEligibilityResponseDto result = popupNotificationEligibilityService.checkEligibility(USER_ID);

        assertThat(result.getEligible()).isTrue();
    }

    @Test
    @DisplayName("존재하지 않는 유저이면 USER_NOT_FOUND 예외가 발생하고 재료를 조회하지 않는다")
    void 유저없음_예외() {
        given(userReader.readById(USER_ID)).willThrow(new AppException(ErrorCode.USER_NOT_FOUND));

        assertThatThrownBy(() -> popupNotificationEligibilityService.checkEligibility(USER_ID))
                .isInstanceOf(AppException.class)
                .hasMessageContaining(ErrorCode.USER_NOT_FOUND.getMessage());

        verifyNoInteractions(userIngredientRepository);
    }
}
