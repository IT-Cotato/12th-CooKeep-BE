package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingBannerResponseDto;
import com.cookeep.cookeep.common.exception.AppException;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingBannerRepository;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingBanner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ShoppingBannerServiceTest {

    @InjectMocks
    private ShoppingBannerService shoppingBannerService;

    @Mock
    private ShoppingBannerRepository shoppingBannerRepository;

    @Test
    @DisplayName("가장 최근 배너의 링크를 내려준다")
    void returnsLatestBannerLink() {
        ShoppingBanner banner = ShoppingBanner.builder()
                .linkUrl("https://link.coupang.com/a/huYKvCnPJQ")
                .build();
        given(shoppingBannerRepository.findFirstByOrderByCreatedAtDescIdDesc()).willReturn(Optional.of(banner));

        ShoppingBannerResponseDto response = shoppingBannerService.getBanner();

        assertThat(response.getLinkUrl()).isEqualTo("https://link.coupang.com/a/huYKvCnPJQ");
    }

    @Test
    @DisplayName("등록된 배너가 없으면 SHOPPING_BANNER_NOT_FOUND 예외를 던진다")
    void throwsWhenNoBanner() {
        given(shoppingBannerRepository.findFirstByOrderByCreatedAtDescIdDesc()).willReturn(Optional.empty());

        assertThatThrownBy(() -> shoppingBannerService.getBanner())
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SHOPPING_BANNER_NOT_FOUND);
    }
}
