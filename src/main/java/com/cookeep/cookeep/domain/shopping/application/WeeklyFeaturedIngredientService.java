package com.cookeep.cookeep.domain.shopping.application;

import com.cookeep.cookeep.domain.shopping.dao.ShoppingKeywordRepository;
import com.cookeep.cookeep.domain.shopping.dao.ShoppingProductRepository;
import com.cookeep.cookeep.domain.shopping.dao.WeeklyFeaturedIngredientRepository;
import com.cookeep.cookeep.domain.shopping.dto.KeywordProductCount;
import com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick;
import com.cookeep.cookeep.domain.shopping.entity.ShoppingKeyword;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;

/**
 * 이번 주 재료 조회 + 없으면 선정 (D4)
 *
 * 트랜잭션을 일부러 쓰지 않는다(NOT_SUPPORTED). 호출한 쪽에 트랜잭션이 있으면 잠시 멈추고,
 * 안의 Repository 호출은 각자 짧은 트랜잭션으로 실행된다.
 * - 동시에 두 요청이 뽑아 week_start_date UNIQUE 충돌이 나도 그 INSERT 트랜잭션만 롤백된다
 *   (하나로 묶여 있으면 트랜잭션 전체가 rollback-only가 되어 커밋 때 UnexpectedRollbackException이 난다)
 * - 충돌 후 다시 읽을 때 새 트랜잭션이라 다른 요청이 커밋한 행이 보인다
 *   (MySQL REPEATABLE READ에서는 같은 트랜잭션 안에서 다시 읽어도 처음 스냅샷만 보인다)
 * - 호출한 쪽이 readOnly 트랜잭션이어도 INSERT는 별도 트랜잭션에서 실행된다
 *
 * 주의: 프록시를 거쳐야 적용되므로 같은 클래스 안에서 this로 부르면 무시된다.
 * 그래서 클래스 전체에 붙였다(getOrPickThisWeek → getOrPick 내부 호출도 이미 트랜잭션 밖에서 실행됨).
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class WeeklyFeaturedIngredientService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private final WeeklyFeaturedIngredientRepository weeklyFeaturedIngredientRepository;
    private final ShoppingProductRepository shoppingProductRepository;
    private final ShoppingKeywordRepository shoppingKeywordRepository;
    private final WeeklyFeaturedIngredientPicker weeklyFeaturedIngredientPicker;

    // 이번 주(Asia/Seoul 기준 월요일 시작) 재료
    public Optional<WeeklyFeaturedIngredient> getOrPickThisWeek() {
        LocalDate weekStart = LocalDate.now(ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return getOrPick(weekStart);
    }

    /**
     * 그 주의 재료를 조회하고, 없으면 뽑아서 저장한다.
     * 상품이 하나도 없으면 저장하지 않고 empty를 반환한다(다음 호출 때 다시 시도).
     */
    public Optional<WeeklyFeaturedIngredient> getOrPick(LocalDate weekStart) {
        Optional<WeeklyFeaturedIngredient> existing =
                weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(weekStart);
        if (existing.isPresent()) {
            return existing;
        }

        Optional<ShoppingKeyword> picked = pickKeyword(weekStart);
        if (picked.isEmpty()) {
            return Optional.empty();
        }
        return saveOrGetExisting(weekStart, picked.get());
    }

    // 선정 규칙으로 키워드를 고른다. 상품이 등록된 재료가 없으면 empty
    private Optional<ShoppingKeyword> pickKeyword(LocalDate weekStart) {
        // 후보 집계와 최근 N주 기록 (이번 주는 빼고 직전 N주)
        List<KeywordProductCount> productCounts = shoppingProductRepository.countProductsByKeyword();
        List<RecentWeeklyPick> recentPicks = weeklyFeaturedIngredientRepository.findPicksBetween(
                weekStart.minusWeeks(ShoppingPolicy.RECENT_EXCLUDE_WEEKS), weekStart);

        Optional<Long> pickedKeywordId = weeklyFeaturedIngredientPicker.pick(productCounts, recentPicks);
        if (pickedKeywordId.isEmpty()) {
            log.error("[이번 주 재료] 상품이 등록된 재료가 없어 선정하지 않음. weekStart={}", weekStart);
            return Optional.empty();
        }

        // 집계 결과에 나온 id라 FK로 존재가 보장된다
        ShoppingKeyword keyword = shoppingKeywordRepository.findById(pickedKeywordId.get())
                .orElseThrow(() -> new IllegalStateException(
                        "선정된 장보기 키워드가 없습니다. keywordId=" + pickedKeywordId.get()));
        return Optional.of(keyword);
    }

    // 저장한다. 다른 요청이 먼저 저장해 UNIQUE 충돌이 나면 저장된 행을 다시 읽는다
    private Optional<WeeklyFeaturedIngredient> saveOrGetExisting(LocalDate weekStart, ShoppingKeyword keyword) {
        try {
            WeeklyFeaturedIngredient saved = weeklyFeaturedIngredientRepository.saveAndFlush(
                    WeeklyFeaturedIngredient.builder()
                            .weekStartDate(weekStart)
                            .shoppingKeyword(keyword)
                            .build());
            log.info("[이번 주 재료] 선정 완료. weekStart={}, keywordId={}, name={}",
                    weekStart, keyword.getId(), keyword.getDisplayName());
            return Optional.of(saved);
        } catch (DataIntegrityViolationException e) {
            log.info("[이번 주 재료] 다른 요청이 먼저 선정해 저장된 재료를 사용. weekStart={}", weekStart);
            Optional<WeeklyFeaturedIngredient> savedByOther =
                    weeklyFeaturedIngredientRepository.findWithKeywordByWeekStartDate(weekStart);
            if (savedByOther.isEmpty()) {
                // week_start_date 충돌이 아닌 다른 제약 위반
                log.error("[이번 주 재료] 저장 실패. weekStart={}, keywordId={}", weekStart, keyword.getId(), e);
            }
            return savedByOther;
        }
    }
}
