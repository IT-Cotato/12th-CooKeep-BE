package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.api.dto.response.ShoppingBannerResponseDto;
import com.cookeep.cookeep.common.exception.AppException;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingBannerRepository;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingBanner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShoppingBannerService {

    private final ShoppingBannerRepository shoppingBannerRepository;

    /**
     * 1인분 장보기 배너 링크를 조회한다. 가장 최근에 등록한 행 1개를 쓴다.
     * 등록된 링크가 없으면 404(SHOPPING_BANNER_NOT_FOUND)를 낸다.
     */
    public ShoppingBannerResponseDto getBanner() {
        ShoppingBanner banner = shoppingBannerRepository.findFirstByOrderByCreatedAtDescIdDesc()
                .orElseThrow(() -> new AppException(ErrorCode.SHOPPING_BANNER_NOT_FOUND));

        return ShoppingBannerResponseDto.from(banner);
    }
}
