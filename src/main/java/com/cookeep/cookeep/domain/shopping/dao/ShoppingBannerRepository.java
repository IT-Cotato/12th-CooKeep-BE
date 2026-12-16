package com.cookeep.cookeep.domain.shopping.dao;

import com.cookeep.cookeep.domain.shopping.entity.ShoppingBanner;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ShoppingBannerRepository extends JpaRepository<ShoppingBanner, Long> {

    // 가장 최근 배너 1개 (created_at이 같으면 나중에 넣은 행)
    // 주의: created_at은 SQL로 INSERT할 때 직접 채워야 한다(NULL이면 DESC 정렬에서 맨 뒤로 밀림)
    Optional<ShoppingBanner> findFirstByOrderByCreatedAtDescIdDesc();
}
