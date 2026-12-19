package com.cookeep.cookeep.domain.shopping.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class WeeklyFeaturedIngredientScheduler {

    private final WeeklyFeaturedIngredientProvider weeklyFeaturedIngredientProvider;

    /**
     * 매주 월요일 00:02에 이번 주 재료를 뽑는다.
     * 기존 월요일 작업(00:00:00, 00:00:05, 00:01:00)과 겹치지 않게 했다.
     * 실패해도 조회 시 이번 주 행이 없으면 그 자리에서 뽑으므로, 여기서는 로그만 남긴다.
     */
    @Scheduled(cron = "0 2 0 * * MON", zone = "Asia/Seoul")
    public void pickThisWeek() {
        try {
            weeklyFeaturedIngredientProvider.getOrPickThisWeek();
        } catch (Exception e) {
            log.error("[이번 주 재료] 스케줄러 선정 실패", e);
        }
    }
}
