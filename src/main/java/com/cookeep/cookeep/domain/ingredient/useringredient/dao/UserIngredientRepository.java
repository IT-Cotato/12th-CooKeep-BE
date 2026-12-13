package com.cookeep.cookeep.domain.ingredient.useringredient.dao;

import com.cookeep.cookeep.domain.ingredient.common.domain.Storage;
import com.cookeep.cookeep.domain.ingredient.common.domain.Type;
import com.cookeep.cookeep.domain.ingredient.useringredient.entity.UserIngredient;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface UserIngredientRepository extends JpaRepository<UserIngredient, Long> {

    List<UserIngredient> findAllByIngredientIdInAndUser_UserId(
            List<Long> ingredientIds,
            Long userId
    );

    // 사용자 전체 식재료 조회 (주간 소비 리포트용)
    List<UserIngredient> findAllByUser_UserId(Long userId);

    // --- 냉장고탭 ---
    // 홈화면 카테고리별 조회
    @Query("SELECT ui FROM UserIngredient ui WHERE ui.user.userId = :userId AND ui.storage = :storage ORDER BY ui.leftDays ASC")
    List<UserIngredient> findByUserIdAndStorage(
            @Param("userId") Long userId,
            @Param("storage") Storage storage
    );

    // 홈화면 좌우스크롤용 페이지
    Page<UserIngredient> findByUser_UserIdAndStorage(
            Long userId,
            Storage storage,
            Pageable pageable
    );

    // 식재료 상세조회
    @Query("SELECT ui FROM UserIngredient ui WHERE ui.ingredientId = :ingredientId AND ui.user.userId = :userId")
    Optional<UserIngredient> findByIngredientIdAndUserId(
            @Param("ingredientId") Long ingredientId,
            @Param("userId") Long userId
    );

    // 카테고리별 분류 + 이름 검색 (storage 있을 때)
    @Query("""
    SELECT ui FROM UserIngredient ui
    LEFT JOIN DefaultIngredient di ON di.id = ui.referenceId AND ui.type = 'DEFAULT'
    LEFT JOIN CustomIngredient ci ON ci.id = ui.referenceId AND ui.type = 'CUSTOM'
    WHERE ui.user.userId = :userId
    AND ui.storage = :storage
    AND (
        LOWER(di.ingredient) LIKE LOWER(CONCAT('%', :searchQuery, '%'))
        OR LOWER(ci.name) LIKE LOWER(CONCAT('%', :searchQuery, '%'))
    )
""")
    Page<UserIngredient> searchIngredientsWithStorage(
            @Param("userId") Long userId,
            @Param("searchQuery") String searchQuery,
            @Param("storage") Storage storage,
            Pageable pageable
    );

    // storage 없을 때 (전체 검색)
    @Query("""
    SELECT ui FROM UserIngredient ui
    LEFT JOIN DefaultIngredient di ON di.id = ui.referenceId AND ui.type = 'DEFAULT'
    LEFT JOIN CustomIngredient ci ON ci.id = ui.referenceId AND ui.type = 'CUSTOM'
    WHERE ui.user.userId = :userId
    AND (
        LOWER(di.ingredient) LIKE LOWER(CONCAT('%', :searchQuery, '%'))
        OR LOWER(ci.name) LIKE LOWER(CONCAT('%', :searchQuery, '%'))
    )
""")
    Page<UserIngredient> searchIngredientsWithoutStorage(
            @Param("userId") Long userId,
            @Param("searchQuery") String searchQuery,
            Pageable pageable
    );

    // --- 푸시 알림 전송 ---
    // 유통기한 임박 식재료 존재 여부 확인
    @Query("""
        SELECT CASE WHEN EXISTS (
            SELECT 1
            FROM UserIngredient ui
            WHERE ui.user.userId = :userId
              AND ui.expirationDate = :expirationDate
        ) THEN true ELSE false END
    """)
    boolean existsByUserIdAndExpirationDate(
            @Param("userId") Long userId,
            @Param("expirationDate") LocalDate expirationDate
    );

    // 최근 식재료 조회 (batchId에 해당하는 식재료 응답)
    @Query("""
        SELECT ui
        FROM UserIngredient ui
        WHERE ui.user.userId = :userId
          AND ui.batchId = :batchId
        ORDER BY ui.ingredientId ASC
    """)
    List<UserIngredient> findByUserIdAndBatchId(
            @Param("userId") Long userId,
            @Param("batchId") String batchId
    );

    // 유통기한 당일(D-0) 식재료를 보유한 유저 ID 조회 (유통기한 알림용)
    // 알림함은 마케팅 수신동의·푸시 설정과 무관하게 항상 적재되어야 하므로 동의 여부로 거르지 않음
    @Query("""
        SELECT DISTINCT ui.user.userId
        FROM UserIngredient ui
        WHERE ui.expirationDate = :today
    """)
    List<Long> findUserIdsWithExpiringToday(
            @Param("today") LocalDate today
    );

}
