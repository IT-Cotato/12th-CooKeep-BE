package com.cookeep.cookeep.domain.shopping.dao;

import com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick;
import com.cookeep.cookeep.domain.shopping.entity.WeeklyFeaturedIngredient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface WeeklyFeaturedIngredientRepository extends JpaRepository<WeeklyFeaturedIngredient, Long> {

    // 그 주의 이번 주 재료. 트랜잭션 밖에서도 쓰이므로 키워드를 함께 읽어 둔다(지연 로딩 오류 방지)
    @Query("""
            SELECT w
            FROM WeeklyFeaturedIngredient w
            JOIN FETCH w.shoppingKeyword
            WHERE w.weekStartDate = :weekStartDate
            """)
    Optional<WeeklyFeaturedIngredient> findWithKeywordByWeekStartDate(@Param("weekStartDate") LocalDate weekStartDate);

    // from 이상 to 미만 주에 뽑힌 기록
    @Query("""
            SELECT new com.cookeep.cookeep.domain.shopping.dto.RecentWeeklyPick(
                w.shoppingKeyword.id, w.weekStartDate)
            FROM WeeklyFeaturedIngredient w
            WHERE w.weekStartDate >= :from
              AND w.weekStartDate < :to
            """)
    List<RecentWeeklyPick> findPicksBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
