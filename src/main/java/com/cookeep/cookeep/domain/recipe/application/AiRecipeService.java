package com.cookeep.cookeep.domain.recipe.application;

import com.cookeep.cookeep.api.dto.request.AiRecipeRequestDto;
import com.cookeep.cookeep.api.dto.response.AiRecipeAdoptResponseDto;
import com.cookeep.cookeep.api.dto.response.AiRecipeResponseDto;
import com.cookeep.cookeep.api.dto.response.AiSessionDetailResponseDto;
import com.cookeep.cookeep.api.dto.response.AiSessionListResponseDto;
import com.cookeep.cookeep.common.exception.AppException;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.domain.cookie.application.CookieService;
import com.cookeep.cookeep.domain.cookie.entity.CookieLog;
import com.cookeep.cookeep.domain.dailyrecipe.dao.DailyRecipeRepository;
import com.cookeep.cookeep.domain.ingredient.customingredient.dao.CustomIngredientRepository;
import com.cookeep.cookeep.domain.ingredient.customingredient.entity.CustomIngredient;
import com.cookeep.cookeep.domain.ingredient.defaultingredient.dao.DefaultIngredientRepository;
import com.cookeep.cookeep.domain.ingredient.defaultingredient.entity.DefaultIngredient;
import com.cookeep.cookeep.domain.ingredient.useringredient.dao.UserIngredientRepository;
import com.cookeep.cookeep.domain.ingredient.useringredient.entity.UserIngredient;
import com.cookeep.cookeep.domain.mycookeep.application.ConsumptionReportService;
import com.cookeep.cookeep.domain.onboarding.application.WeeklyGoalService;
import com.cookeep.cookeep.domain.onboarding.entity.GoalActionType;
import com.cookeep.cookeep.domain.recipe.dao.AiMessageRepository;
import com.cookeep.cookeep.domain.recipe.dao.AiRecipeRepository;
import com.cookeep.cookeep.domain.recipe.dao.AiSessionRepository;
import com.cookeep.cookeep.domain.recipe.dto.*;
import com.cookeep.cookeep.domain.recipe.entity.*;
import com.cookeep.cookeep.domain.user.application.UserReader;
import com.cookeep.cookeep.domain.user.dao.UserRepository;
import com.cookeep.cookeep.domain.user.entity.User;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.stream.Stream;


@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class AiRecipeService {

    private static final int MAX_RETRY_COUNT = 5;
    private static final int URGENT = 0;
    private static final int RANDOM_MIN_SELECT_COUNT = RandomRecipePolicy.RANDOM_MIN_SELECT_COUNT;
    private static final int RANDOM_SELECTION_MAX_ATTEMPTS = RandomRecipePolicy.RANDOM_SELECTION_MAX_ATTEMPTS;

    private final GeminiService geminiService;
    private final AiSessionRepository aiSessionRepository;
    private final AiMessageRepository aiMessageRepository;
    private final AiRecipeRepository aiRecipeRepository;
    private final ObjectMapper objectMapper;
    private final UserIngredientRepository userIngredientRepository;
    private final DefaultIngredientRepository defaultIngredientRepository;
    private final CustomIngredientRepository customIngredientRepository;
    private final CookieService cookieService;
    private final YoutubeSearchService youtubeSearchService;
    private final ConsumptionReportService consumptionReportService;
    private final DailyRecipeRepository dailyRecipeRepository;
    private final WeeklyGoalService weeklyGoalService;
    private final UserRepository userRepository;
    private final AiRateLimitService rateLimitService;
    private final UserReader userReader;
    private final AiRecipeCacheService aiRecipeCacheService;
    private final GeminiQueueService geminiQueueService;
    private final GenerationCancellationRegistry cancellationRegistry;

    // sessionId 유무에 따라 신규/재요청 로직 분기
    public AiRecipeResponseDto generateRecipe(Long userId, AiRecipeRequestDto request, String requestId) {
        validateRequest(request);

        // sessionId가 null이면 신규 생성 (INITIAL_REQUEST)
        if (request.getSessionId() == null) {
            return generateInitialRecipe(userId, request, requestId);
        }

        // sessionId가 있으면 재요청 (RETRY_REQUEST)
        return regenerateRecipe(userId, request.getSessionId(), requestId);
    }

    // 1. 새 레시피 요청
    private AiRecipeResponseDto generateInitialRecipe(Long userId, AiRecipeRequestDto request, String requestId) {

        try {
            cancellationRegistry.registerOwner(requestId, userId);

            // 0. 필수 입력 필드 검증
            if (request == null || request.getIngredientIds() == null || request.getIngredientIds().isEmpty()) {
                throw new AppException(ErrorCode.RECIPE_INGREDIENTS_REQUIRED);
            }

            if (request.getFeature() == null) {
                throw new AppException(ErrorCode.INVALID_FEATURE);
            }

            // RateLimit 검증
            rateLimitService.validate(userId);

            // 1. 해당 유저의 재료 조회
            List<UserIngredient> userIngredients = userIngredientRepository
                    .findAllByIngredientIdInAndUser_UserId(request.getIngredientIds(), userId);

            if (userIngredients.isEmpty()) {
                throw new AppException(ErrorCode.INGREDIENT_NOT_FOUND);
            }

            if (userIngredients.size() != request.getIngredientIds().size()) {
                throw new AppException(ErrorCode.INGREDIENT_NOT_FOUND);
            }

            // 2. 재료 정보를 IngredientDetailDto로 변환
            List<IngredientDetailDto> enrichedIngredients =
                    enrichIngredientsFromUserIngredients(userIngredients);

            // 3. 유통기한 임박 식재료 포함 여부 확인
            boolean hasUrgent = userIngredients.stream()
                    .anyMatch(ui -> ui.getLeftDays() == 0);

            List<String> dislikedIngredients = getDislikedIngredients(userId);

            // ── AI 호출을 세션 저장보다 먼저 ──
            // 캐시 조회
            String cacheKey = aiRecipeCacheService.buildCacheKey(
                    request.getIngredientIds(), request.getFeature(), dislikedIngredients);
            GeminiRecipeResponseDto aiResponse = aiRecipeCacheService.get(cacheKey);

            // 4. AI 레시피 생성 (이름 + 단위만 전달, AI가 quantity 생성)
            if (aiResponse != null) {
                // 신규 세션이므로 기존 제목 목록은 빈 리스트 → 캐시 제목 중복 없음
                log.info("AI 레시피 캐시 히트. key={}", cacheKey);
                validateAiResponse(aiResponse, dislikedIngredients);
            } else {
                aiResponse = geminiQueueService.generateRecipe(
                        requestId, enrichedIngredients, request.getFeature(), dislikedIngredients);
                validateAiResponse(aiResponse, dislikedIngredients);
                aiRecipeCacheService.put(cacheKey, aiResponse);
            }

            // 체크포인트 1: AI 응답 직후, 세션 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 5. 세션 생성
            AiSession session = AiSession.builder()
                    .userId(userId)
                    .feature(request.getFeature())
                    .attemptNumber(1)
                    .isCompleted(false)
                    .userIngredientIds(writeEnrichedIngredientsAsJson(enrichedIngredients))
                    .build();
            aiSessionRepository.save(session);

            // 입력한 재료 저장 (채택시 차감)
            session.setIngredientIdsJson(writeIngredientIdsAsJson(request.getIngredientIds()));

            // 메시지 db에 저장
            saveInitialUserMessage(session, request);
            // 세션 제목 업데이트
            updateSessionTitle(session, aiResponse);

            // 6. 유튜브 검색어로 실제 영상 조회
//        List<YoutubeReferenceDto> youtubeReferences =
//                youtubeSearchService.searchVideos(aiResponse.getYoutubeSearchQueries());
            CompletableFuture<List<YoutubeReferenceDto>> youtubeFuture =
                    youtubeSearchService.searchVideosAsync(aiResponse.getYoutubeSearchQueries());
            cancellationRegistry.register(requestId, youtubeFuture);

            List<YoutubeReferenceDto> youtubeReferences;
            try {
                youtubeReferences = youtubeFuture.get();
            } catch (CancellationException e) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (ExecutionException e) {
                log.error("유튜브 검색 중 예상치 못한 오류", e);
                youtubeReferences = new ArrayList<>();
            }

            // 체크포인트 2: 유튜브 검색 직후, 최종 메시지 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 7. 레시피 저장
            saveAiMessageWithYoutubeReferences(session, aiResponse, youtubeReferences, MessageType.INITIAL_REQUEST, dislikedIngredients);

            // 8. 응답 반환
            return AiRecipeResponseDto.builder()
                    .sessionId(session.getId())
                    .changeCount(session.getAttemptNumber())
                    .feature(request.getFeature())
                    .recipe(aiResponse)
                    .youtubeReferences(youtubeReferences)
                    .usedIngredientCount(countActuallyUsedIngredients(aiResponse, request.getIngredientIds()))
                    .build();
        } finally {
            cancellationRegistry.clear(requestId);
        }
    }

    // 2. 레시피 재요청
    public AiRecipeResponseDto regenerateRecipe(Long userId, Long sessionId, String requestId) {

        try {
            cancellationRegistry.registerOwner(requestId, userId);

            // 1. 세션 조회 및 검증
            if (sessionId == null) {
                throw new AppException(ErrorCode.RECIPE_SESSIONID_REQUIRED);
            }

            AiSession session = aiSessionRepository.findByIdAndUserId(sessionId, userId)
                    .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

            if (session.getIsCompleted()) {
                throw new AppException(ErrorCode.SESSION_ALREADY_COMPLETED);
            }

            if (session.getAttemptNumber() >= MAX_RETRY_COUNT) {
                throw new AppException(ErrorCode.AI_RECIPE_CHANGE_LIMIT_EXCEEDED);
            }


            if (session.getFeature() == null) {
                throw new AppException(ErrorCode.SESSION_FEATURE_NOT_FOUND);
            }

            // RateLimit 검증
            rateLimitService.validate(userId);

            // 2. 이전 재료 복원 (이미 이름 + 단위 포함)
            List<IngredientDetailDto> ingredients = readIngredientsFromSession(session);
            if (ingredients == null || ingredients.isEmpty()) {
                throw new AppException(ErrorCode.SESSION_INGREDIENTS_NOT_FOUND);
            }

            // 3. 이전 레시피 제목 목록 조회
            List<String> excludedTitles = extractRecipeTitlesFromMessages(sessionId);

            // 4. 재요청 메시지 저장 (role=USER, RETRY_REQUEST)
            saveSimpleUserMessage(session, MessageType.RETRY_REQUEST);

            List<String> dislikedIngredients = getDislikedIngredients(userId);

            // 5. AI 호출 (제외 리스트 포함)
            GeminiRecipeResponseDto aiResponse = geminiQueueService.generateRecipeWithExclusion(
                    requestId,
                    ingredients,
                    //session.getDifficulty(),
                    session.getFeature(),
                    excludedTitles,
                    dislikedIngredients
            );

            validateAiResponse(aiResponse, dislikedIngredients);

            // 체크포인트 1: AI 응답 직후, 세션 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 6. 시도 횟수 증가 및 저장
            session.increaseAttempt();
            aiSessionRepository.save(session);

            // 7. 세션 제목 업데이트
            updateSessionTitle(session, aiResponse);

            // 8. 유튜브 검색어로 실제 영상 조회
            CompletableFuture<List<YoutubeReferenceDto>> youtubeFuture =
                    youtubeSearchService.searchVideosAsync(aiResponse.getYoutubeSearchQueries());
            cancellationRegistry.register(requestId, youtubeFuture);

            List<YoutubeReferenceDto> youtubeReferences;
            try {
                youtubeReferences = youtubeFuture.get();
            } catch (CancellationException e) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (ExecutionException e) {
                log.error("유튜브 검색 중 예상치 못한 오류", e);
                youtubeReferences = new ArrayList<>();
            }

            // 체크포인트 2: 유튜브 검색 직후, 최종 메시지 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 9. 재요청 레시피 저장
            saveAiMessageWithYoutubeReferences(session, aiResponse, youtubeReferences, MessageType.RETRY_REQUEST, dislikedIngredients);


            // 10. 응답 반환
            return AiRecipeResponseDto.builder()
                    .sessionId(session.getId())
                    .changeCount(session.getAttemptNumber())
                    .feature(session.getFeature())
                    .recipe(aiResponse)
                    .youtubeReferences(youtubeReferences)
                    .usedIngredientCount(countActuallyUsedIngredients(aiResponse, ingredients.stream().map(IngredientDetailDto::getIngredientId).toList()))
                    .build();
        } finally {
                cancellationRegistry.clear(requestId);
            }
    }

    // 3. 레시피 채택
    public AiRecipeAdoptResponseDto adoptRecipe(Long userId, Long sessionId) {
        // 1. 세션 조회
        AiSession session = aiSessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

        // 2. 이미 채택된 세션인지 확인
        if (session.getIsCompleted()) {
            throw new AppException(ErrorCode.SESSION_ALREADY_COMPLETED);
        }

        String rawContent = getLastAiMessage(session).getContent();
        AiRecipe savedRecipe = saveAdoptedRecipe(session, rawContent, userId);

        // 3. USER 채택 메시지 저장
        saveSimpleUserMessage(session, MessageType.ADOPT_RECIPE);

        // 4. 세션 완료 처리
        session.complete();

        // 5. 레시피 채택 시 COOKING 목표 카운트 증가
        boolean cookingGoalAchieved = weeklyGoalService.handleGoalProgress(userId, GoalActionType.COOKING);

        // 6. 최초 레시피 채택 온보딩 쿠키 지급 (일회성)
        boolean rewardGranted = grantFirstRecipeRewardIfEligible(userId);

        // 7. 세션의 ingredientIds 조회
        List<Long> requestedIngredientIds;
        try {
            requestedIngredientIds = objectMapper.readValue(
                    session.getIngredientIdsJson(),
                    new TypeReference<List<Long>>() {}
            );
        } catch (Exception e) {
            log.error("❌ingredientIdsJson 파싱 실패", e);
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        GeminiRecipeResponseDto parsedRecipe;
        try {
            parsedRecipe = objectMapper.readValue(rawContent, GeminiRecipeResponseDto.class);
        } catch (Exception e) {
            log.error("❌ 채택 시 레시피 파싱 실패", e);
            throw new AppException(ErrorCode.AI_RESPONSE_PARSE_FAILED);
        }

        // 요청했던 재료 중 실제 steps에서 사용된 것만 남김 (엣지케이스 방지)
        List<Long> ingredientIds = resolveValidatedUsedIngredientIds(parsedRecipe, requestedIngredientIds)
                .stream()
                .toList();

        // 8. 임박 재료(leftDays=0) 포함 세션이면 쿠키 지급 (하루 1회)
        boolean urgentRewardGranted = grantUrgentCookieRewardIfEligible(userId, ingredientIds);

        // 9. 요청 재료 소비 처리 후 USE_EXPIRING_INGREDIENT 주간 목표 카운트 증가
        boolean expiringGoalAchieved = consumeIngredientsAndTrackExpiringGoal(userId, ingredientIds);

        // 10. COOKING / USE_EXPIRING_INGREDIENT 중 하나라도 달성되면 weeklyGoalAchieved = true
        boolean weeklyGoalAchieved = cookingGoalAchieved || expiringGoalAchieved;

        // 11. CookieRewardDto 빌드
        List<CookieLog.CookieLogType> grantedTypes = new java.util.ArrayList<>();
        int totalPoints = 0;
        if (rewardGranted) {
            grantedTypes.add(CookieLog.CookieLogType.ONBOARDING_RECIPE);
            totalPoints += CookieLog.CookieLogType.ONBOARDING_RECIPE.getDefaultAmount();
        }
        if (urgentRewardGranted) {
            grantedTypes.add(CookieLog.CookieLogType.BONUS_URGENT_INGREDIENT_USE);
            totalPoints += CookieLog.CookieLogType.BONUS_URGENT_INGREDIENT_USE.getDefaultAmount();
        }
        if (weeklyGoalAchieved) {
            grantedTypes.add(CookieLog.CookieLogType.BONUS_WEEKLY_GOAL_ACHIEVE);
            totalPoints += CookieLog.CookieLogType.BONUS_WEEKLY_GOAL_ACHIEVE.getDefaultAmount();
        }
        com.cookeep.cookeep.api.dto.response.CookieRewardDto rewardInfo =
                com.cookeep.cookeep.api.dto.response.CookieRewardDto.builder()
                        .granted(!grantedTypes.isEmpty())
                        .points(totalPoints)
                        .types(grantedTypes)
                        .currentCookieCount(cookieService.getMyCookies(userId))
                        .build();

        return AiRecipeAdoptResponseDto.builder()
                .sessionId(session.getId())
                .recipeId(savedRecipe.getId())
                .message("레시피가 성공적으로 채택되었습니다.")
                .completedAt(session.getCompletedAt())
                .reward(rewardInfo)
                .build();
    }

    // (MAIN06-1) AI 대화 목록 전체 조회
    @Transactional(readOnly = true)
    public AiSessionListResponseDto getAllSessions(Long userId) {
        List<AiSession> allSessions = aiSessionRepository
                .findAllByUserIdOrderByIsPinnedDescUpdatedAtDesc(userId);

        // 즐겨찾기 대화 별도 정렬
        List<AiSessionListResponseDto.SessionSummary> pinned = allSessions.stream()
                .filter(session -> Boolean.TRUE.equals(session.getIsPinned()))
                .sorted((s1, s2) -> s2.getCreatedAt().compareTo(s1.getCreatedAt()))
                .map(AiSessionListResponseDto.SessionSummary::from)
                .collect(Collectors.toList());

        // 일반 대화 정렬
        List<AiSessionListResponseDto.SessionSummary> sessions = allSessions.stream()
                .filter(session -> !Boolean.TRUE.equals(session.getIsPinned()))
                .sorted((s1, s2) -> s2.getCreatedAt().compareTo(s1.getCreatedAt()))
                .map(AiSessionListResponseDto.SessionSummary::from)
                .collect(Collectors.toList());

        return AiSessionListResponseDto.builder()
                .pinned(pinned)
                .sessions(sessions)
                .build();
    }

    // (MAIN06-2) AI 대화 상세 내역 전체 조회
    @Transactional(readOnly = true)
    public AiSessionDetailResponseDto getSessionDetail(Long userId, Long sessionId) {
        // 1. 세션 조회 및 권한 검증
        AiSession session = aiSessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

        // 2. 세션 내 모든 메시지 조회
        List<AiMessage> messages = aiMessageRepository.findAllBySessionIdOrderByCreatedAtAsc(sessionId);

        return AiSessionDetailResponseDto.builder()
                .sessionId(session.getId())
                .feature(session.getFeature())
                .isCompleted(Boolean.TRUE.equals(session.getIsCompleted()))
                .messages(messages.stream()
                        .map(AiSessionDetailResponseDto.MessageItem::from)
                        .toList())
                .build();
    }

    // (MAIN06-3) AI 대화 세션 삭제
    public void deleteSession(Long userId, Long sessionId) {
        // 1. 세션 조회
        AiSession session = aiSessionRepository.findById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

        // 2. 본인 세션인지 확인
        if (!session.getUserId().equals(userId)) {
            throw new AppException(ErrorCode.AI_SESSION_FORBIDDEN);
        }

        // 데일리레시피 등록 여부 검사
        if (dailyRecipeRepository.existsByAiRecipe_Session_Id(sessionId)) {
            throw new AppException(ErrorCode.RECIPE_DELETE_NOT_ALLOWED);
        }

        // 3. 연관 레시피&메시지 삭제
        aiRecipeRepository.deleteBySessionId(sessionId);
        aiMessageRepository.deleteBySessionId(sessionId);

        // 4. 세션 삭제
        aiSessionRepository.delete(session);

    }

    // (MAIN07) AI 대화 세션 즐겨찾기 추가/삭제
    public void toggleFavorite(Long userId, Long sessionId) {
        // 1. 세션 조회
        AiSession session = aiSessionRepository.findById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

        // 2. 본인 세션 여부 체크
        if (!session.getUserId().equals(userId)) {
            throw new AppException(ErrorCode.AI_SESSION_FORBIDDEN);
        }

        // 3. 즐겨찾기 상태 변경 (T -> F / F -> T)
        if (Boolean.TRUE.equals(session.getIsPinned())) {
            session.unpin();
        } else {
            session.pin();
        }

        // 4. 저장
        aiSessionRepository.save(session);
    }

    // 세션 제목 수정
    public void updateSessionTitle(Long userId, Long sessionId, String newTitle) {

        // 빈 제목 방지
        if (newTitle == null || newTitle.isBlank()) {
            throw new AppException(ErrorCode.TITLE_INVALID_VALUE);
        }

        // 100자 이상 제목 방지
        if (newTitle.trim().length() > 100) {
            throw new AppException(ErrorCode.TITLE_TOO_LONG);
        }

        AiSession session = aiSessionRepository.findById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

        if (!session.getUserId().equals(userId)) {
            throw new AppException(ErrorCode.AI_SESSION_FORBIDDEN);
        }

        session.setTitle(newTitle.trim());
        aiSessionRepository.save(session);

    }

    // 랜덤레시피 생성
    public AiRecipeResponseDto generateRandomRecipe(Long userId, String requestId) {

        try {
            cancellationRegistry.registerOwner(requestId, userId);

            // 1. RateLimit (기존 재사용)
            rateLimitService.validate(userId);

            // 2. 전체 냉장고 재료 조회 (Storage 구분 없이)
            List<UserIngredient> allUserIngredients =
                    userIngredientRepository.findAllByUser_UserId(userId);
            if (allUserIngredients.size() < RANDOM_MIN_SELECT_COUNT) {
                throw new AppException(ErrorCode.RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH);
            }

            // 3. 변환 (기존 enrichIngredientsFromUserIngredients 재사용)
            List<IngredientDetailDto> enrichedAll =
                    enrichIngredientsFromUserIngredients(allUserIngredients);

            List<String> dislikedIngredients = getDislikedIngredients(userId);

            // 4~5. AI 호출 + 검증 (개수 부족 시 자동 재시도)
            RandomRecipeResult result = generateAndValidateRandomRecipe(
                    requestId,
                    () -> geminiQueueService.generateRandomRecipe(requestId, enrichedAll, dislikedIngredients),
                    allUserIngredients
            );
            GeminiRecipeResponseDto aiResponse = result.aiResponse();
            List<Long> selectedIds = result.selectedIds();
            validateAiResponse(aiResponse, dislikedIngredients);

            // ✅ 체크포인트 1: AI 응답 직후, 세션 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 6. 세션 생성 (feature=ANY 고정)
            AiSession session = AiSession.builder()
                    .userId(userId)
                    .feature(Feature.ANY)
                    .attemptNumber(1)
                    .isCompleted(false)
                    .userIngredientIds(writeEnrichedIngredientsAsJson(enrichedAll)) // 전체 풀 보관(감사용)
                    .build();
            aiSessionRepository.save(session);

            // 7. 차감 대상은 "AI가 실제 선택한 재료"만 저장
            session.setIngredientIdsJson(writeIngredientIdsAsJson(selectedIds));

            // 8. 유저 메시지 저장 (신규)
            saveRandomUserMessage(session, MessageType.RANDOM_INITIAL_REQUEST,
                    allUserIngredients.stream().map(UserIngredient::getIngredientId).toList());

            // 9. 세션 제목 업데이트 (기존 재사용)
            updateSessionTitle(session, aiResponse);

            // 10. 유튜브 검색 (기존 재사용)
            CompletableFuture<List<YoutubeReferenceDto>> youtubeFuture =
                    youtubeSearchService.searchVideosAsync(aiResponse.getYoutubeSearchQueries());
            cancellationRegistry.register(requestId, youtubeFuture);

            List<YoutubeReferenceDto> youtubeReferences;
            try {
                youtubeReferences = youtubeFuture.get();
            } catch (CancellationException e) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (ExecutionException e) {
                log.error("유튜브 검색 중 예상치 못한 오류", e);
                youtubeReferences = new ArrayList<>();
            }

            // ✅ 체크포인트2: 유튜브 검색 직후
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            // 11. AI 메시지 저장 (기존 saveAiMessageWithYoutubeReferences 재사용 — validateAiResponse 포함)
            saveAiMessageWithYoutubeReferences(session, aiResponse, youtubeReferences,
                    MessageType.RANDOM_INITIAL_REQUEST, dislikedIngredients);

            return AiRecipeResponseDto.builder()
                    .sessionId(session.getId())
                    .changeCount(session.getAttemptNumber())
                    .feature(Feature.ANY)
                    .recipe(aiResponse)
                    .youtubeReferences(youtubeReferences)
                    .usedIngredientCount(countActuallyUsedIngredients(aiResponse, selectedIds))
                    .build();
        } finally {
            cancellationRegistry.clear(requestId);
        }
    }

    // 랜덤레시피 재요청
    public AiRecipeResponseDto regenerateRandomRecipe(Long userId, Long sessionId, String requestId) {

        try {
            cancellationRegistry.registerOwner(requestId, userId);

            if (sessionId == null) {
                throw new AppException(ErrorCode.RECIPE_SESSIONID_REQUIRED);
            }

            AiSession session = aiSessionRepository.findByIdAndUserId(sessionId, userId)
                    .orElseThrow(() -> new AppException(ErrorCode.AI_SESSION_NOT_FOUND));

            if (session.getIsCompleted()) {
                throw new AppException(ErrorCode.SESSION_ALREADY_COMPLETED);
            }
            if (session.getAttemptNumber() >= MAX_RETRY_COUNT) {
                throw new AppException(ErrorCode.AI_RECIPE_CHANGE_LIMIT_EXCEEDED);
            }

            rateLimitService.validate(userId);

            // 매번 전체 냉장고 재조회 (캐시 미적용이므로 매번 최신 상태 반영)
            List<UserIngredient> allUserIngredients =
                    userIngredientRepository.findAllByUser_UserId(userId);
            if (allUserIngredients.size() < RANDOM_MIN_SELECT_COUNT) {
                throw new AppException(ErrorCode.RANDOM_RECIPE_INGREDIENT_NOT_ENOUGH);
            }
            List<IngredientDetailDto> enrichedAll =
                    enrichIngredientsFromUserIngredients(allUserIngredients);

            // 이전 추천 레시피 제목 제외 (기존 extractRecipeTitlesFromMessages 재사용)
            List<String> excludedTitles = extractRecipeTitlesFromMessages(sessionId);

            List<String> dislikedIngredients = getDislikedIngredients(userId);

            RandomRecipeResult result = generateAndValidateRandomRecipe(
                    requestId,
                    () -> geminiQueueService.generateRandomRecipeWithExclusion(requestId, enrichedAll, dislikedIngredients, excludedTitles),
                    allUserIngredients
            );
            GeminiRecipeResponseDto aiResponse = result.aiResponse();
            List<Long> selectedIds = result.selectedIds();
            validateAiResponse(aiResponse, dislikedIngredients);

            // ✅ 체크포인트 1: AI 응답 직후, 세션 저장 전
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            saveRandomUserMessage(session, MessageType.RANDOM_RETRY_REQUEST,
                    allUserIngredients.stream().map(UserIngredient::getIngredientId).toList());

            session.increaseAttempt();
            session.setUserIngredientIds(writeEnrichedIngredientsAsJson(enrichedAll));
            session.setIngredientIdsJson(writeIngredientIdsAsJson(selectedIds));
            aiSessionRepository.save(session);

            updateSessionTitle(session, aiResponse);

            // 유튜브 검색
            CompletableFuture<List<YoutubeReferenceDto>> youtubeFuture =
                    youtubeSearchService.searchVideosAsync(aiResponse.getYoutubeSearchQueries());
            cancellationRegistry.register(requestId, youtubeFuture);

            List<YoutubeReferenceDto> youtubeReferences;
            try {
                youtubeReferences = youtubeFuture.get();
            } catch (CancellationException e) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            } catch (ExecutionException e) {
                log.error("유튜브 검색 중 예상치 못한 오류", e);
                youtubeReferences = new ArrayList<>();
            }

            // ✅ 체크포인트2: 유튜브 검색 직후
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            saveAiMessageWithYoutubeReferences(session, aiResponse, youtubeReferences,
                    MessageType.RANDOM_RETRY_REQUEST, dislikedIngredients);

            return AiRecipeResponseDto.builder()
                    .sessionId(session.getId())
                    .changeCount(session.getAttemptNumber())
                    .feature(Feature.ANY)
                    .recipe(aiResponse)
                    .youtubeReferences(youtubeReferences)
                    .usedIngredientCount(countActuallyUsedIngredients(aiResponse, selectedIds))
                    .build();
        } finally {
            cancellationRegistry.clear(requestId);
        }
    }

    // --- 내부 메서드 ---

    // 요청 검증
    private void validateRequest(AiRecipeRequestDto request) {
        // 신규 요청 (sessionId가 null)인 경우에만 재료와 난이도 검증
        if (request.getSessionId() == null) {
            if (request.getIngredientIds() == null || request.getIngredientIds().isEmpty()) {
                throw new AppException(ErrorCode.RECIPE_INGREDIENTS_REQUIRED);
            }
            if (request.getFeature() == null) {
                throw new AppException(ErrorCode.INVALID_FEATURE);
            }
        }
        // 재요청은 기존 세션에서 정보 가져옴
    }

    // UserIngredient 엔티티에서 IngredientDetailDto로 변환
    private List<IngredientDetailDto> enrichIngredientsFromUserIngredients(
            List<UserIngredient> userIngredients
    ) {
        return userIngredients.stream()
                .map(ui -> {
                    // user_ingredient에서 참조하는 default 또는 custom ingredient의 이름 가져오기
                    String name = getIngredientName(ui.getType().name(), ui.getReferenceId());

                    return IngredientDetailDto.builder()
                            .ingredientId(ui.getIngredientId())
                            .name(name)
                            .quantity(null) // AI가 생성
                            .unit(ui.getUnit().getDisplayName())
                            .build();
                })
                .collect(Collectors.toList());
    }

    // AI 메시지에서 레시피 제목 추출
    private List<String> extractRecipeTitlesFromMessages(Long sessionId) {
        List<AiMessage> aiMessages = aiMessageRepository.findAllBySessionIdAndRoleAi(sessionId);

        return aiMessages.stream()
                .map(message -> {
                    try {
                        GeminiRecipeResponseDto recipe = objectMapper.readValue(
                                message.getContent(),
                                GeminiRecipeResponseDto.class
                        );
                        return recipe.getTitle();
                    } catch (Exception e) {
                        log.warn("레시피 제목 파싱 실패: {}", message.getId());
                        throw new AppException(ErrorCode.RECIPE_TITLE_PARSE_FAILED);
                    }
                })
                .filter(title -> title != null && !title.isBlank())
                .collect(Collectors.toList());
    }

    // 마지막 AI 메시지 조회
    private AiMessage getLastAiMessage(AiSession session) {
        return aiMessageRepository.findTopBySessionAndRoleOrderByCreatedAtDesc(session, Role.AI)
                .orElseThrow(() -> new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT));
    }

    // 채택된 레시피 저장
    private AiRecipe saveAdoptedRecipe(AiSession session, String rawAiContent, Long userId) {
        try {
            JsonNode root = objectMapper.readTree(rawAiContent);
            String title = root.get("title").asText();
            String ingredientsJson =
                    objectMapper.writeValueAsString(root.get("ingredients"));
            String stepsJson =
                    objectMapper.writeValueAsString(root.get("steps"));
            String youtubeUrlJson =
                    objectMapper.writeValueAsString(root.get("youtube_references"));
            String youtubeSearchQueriesJson =
                    objectMapper.writeValueAsString(root.get("youtube_search_queries"));

            AiRecipe aiRecipe = AiRecipe.builder()
                    .title(title)
                    .ingredientsJson(ingredientsJson)
                    .stepsJson(stepsJson)
                    .youtubeUrlJson(youtubeUrlJson)
                    .userId(userId)
                    .session(session)
                    .build();

            aiRecipe.setYoutubeSearchQueries(youtubeSearchQueriesJson);

            return aiRecipeRepository.save(aiRecipe);
        } catch (Exception e) {
            log.error("채택 레시피 저장 실패", e);
            throw new AppException(ErrorCode.AI_SEARCH_FAILED);
        }
    }

    // 재료이름조회
    private String getIngredientName(String type, Long referenceId) {
        if ("DEFAULT".equals(type)) {
            return defaultIngredientRepository.findById(referenceId)
                    .map(DefaultIngredient::getIngredient)
                    .orElseThrow(() -> {
                        log.error("❌ DefaultIngredient 조회 실패. type={}, referenceId={}", type, referenceId);
                        return new AppException(ErrorCode.INGREDIENT_NOT_FOUND);
                    });
        } else if ("CUSTOM".equals(type)) {
            return customIngredientRepository.findById(referenceId)
                    .map(CustomIngredient::getName)
                    .orElseThrow(() -> {
                        log.error("❌ CustomIngredient 조회 실패. type={}, referenceId={}", type, referenceId);
                        return new AppException(ErrorCode.INGREDIENT_NOT_FOUND);
                    });
        }
        throw new AppException(ErrorCode.INVALID_INGREDIENT_TYPE);
    }

    // 재료 JSON 형식 변환
    private String writeIngredientIdsAsJson(List<Long> ingredientIds) {
        try {
            return objectMapper.writeValueAsString(ingredientIds);
        } catch (Exception e) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    private String writeEnrichedIngredientsAsJson(List<IngredientDetailDto> enrichedIngredients) {
        try {
            return objectMapper.writeValueAsString(enrichedIngredients);
        } catch (Exception e) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    // 세션에서 재료 조회
    private List<IngredientDetailDto> readIngredientsFromSession(AiSession session) {
        try {
            return objectMapper.readValue(
                    session.getUserIngredientIds(),
                    new TypeReference<>() {}
            );
        } catch (Exception e) {
            throw new AppException(ErrorCode.AI_RESPONSE_PARSE_FAILED);
        }
    }

    // 유저 메시지 저장 (초기메시지)
    private void saveInitialUserMessage(AiSession session, AiRecipeRequestDto request) {
        try {
            // USER 메시지 content에 재료 + 타입 설명 저장 (요구사항 충족)
            var payload = new java.util.LinkedHashMap<String, Object>();
            payload.put("type", MessageType.INITIAL_REQUEST.name());
            payload.put("message", MessageType.INITIAL_REQUEST.getDescription());
            payload.put("ingredients", request.getIngredientIds());

            String content = objectMapper.writeValueAsString(payload);

            AiMessage userMsg = AiMessage.userMessage(session, MessageType.INITIAL_REQUEST, content);
            aiMessageRepository.save(userMsg);
            // flush해서 유저 메시지 먼저 저장
            aiMessageRepository.flush();

        } catch (Exception e) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    // 유저 메시지 저장 (재요청/채택 메시지)
    private void saveSimpleUserMessage(AiSession session, MessageType type) {
        String content = type.getDescription();
        AiMessage userMsg = AiMessage.userMessage(session, type, content);
        aiMessageRepository.save(userMsg);
        // flush해서 유저 메시지 먼저 저장
        aiMessageRepository.flush();
    }

    // 세션 제목 업데이트
    private void updateSessionTitle(AiSession session, GeminiRecipeResponseDto aiResponse) {
        if (aiResponse == null || aiResponse.getTitle() == null) {
            throw new AppException(ErrorCode.AI_RECIPE_TITLE_MISSING);
        }

        session.setTitle(aiResponse.getTitle());
        aiSessionRepository.save(session);
    }

    // 임박 식재료 레시피 채택 시 리워드 지급
    private boolean grantUrgentCookieRewardIfEligible(Long userId, List<Long> ingredientIds) {
        if (ingredientIds == null || ingredientIds.isEmpty()) {
            return false;
        }

        // 세션에 요청된 재료 중 leftDays == 0인 항목이 있는지 확인
        List<UserIngredient> targets = userIngredientRepository
                .findAllByIngredientIdInAndUser_UserId(ingredientIds, userId);

        if (targets.isEmpty()) {
            return false;
        }

        boolean hasUrgent = targets.stream()
                .anyMatch(ui -> ui.getLeftDays() == URGENT);

        if (!hasUrgent) {
            return false;
        }

        CookieLog.CookieLogType urgentType =
                CookieLog.CookieLogType.BONUS_URGENT_INGREDIENT_USE;

        // 1일 1회 제한 + DailyCookieGrant 자동 기록
        boolean granted = cookieService.grantDailyCookie(userId, urgentType);

        if (granted) {
            log.info("임박 재료 쿠키 {}개 지급 완료 - userId={}",
                    urgentType.getDefaultAmount(), userId);
        } else {
            log.info("임박 재료 쿠키 오늘 이미 지급됨 - userId={}", userId);
        }

        return granted;

    }

    private boolean consumeIngredientsAndTrackExpiringGoal(Long userId, List<Long> ingredientIds) {
        if (ingredientIds == null || ingredientIds.isEmpty()) {
            log.info("재료 차감 생략 - ingredientIds 없음: userId={}", userId);
            return false;
        }

        List<UserIngredient> targets = userIngredientRepository
                .findAllByIngredientIdInAndUser_UserId(ingredientIds, userId);

        if (targets.isEmpty()) {
            log.warn("재료 차감 생략 - 유효한 재료 없음: userId={}", userId);
            return false;
        }

        // 주간 소비 리포트 기록 (차감/삭제 전에 호출해야 leftDays 읽기 가능)
        consumptionReportService.markConsumed(userId, targets);

        // 임박 재료(leftDays=0) 개수 계산 (차감/삭제 전)
        long urgentCount = targets.stream()
                .filter(ui -> ui.getLeftDays() == URGENT)
                .count();

        // 재료 수량 차감 또는 삭제
        for (UserIngredient ui : targets) {
            int currentQty = ui.getQuantity();
            if (currentQty > 1) {
                ui.updateQuantity(currentQty - 1);
                log.info("재료 수량 차감: ingredientId={}, {} → {}",
                        ui.getIngredientId(), currentQty, currentQty - 1);
            } else {
                // quantity == 1이면 -1 = 0, 섭취 완료로 삭제
                userIngredientRepository.delete(ui);
                log.info("재료 삭제(수량 0): ingredientId={}", ui.getIngredientId());
            }
        }

        // USE_EXPIRING_INGREDIENT 목표 카운트 증가 (임박 재료 개수만큼)
        boolean expiringGoalAchieved = false;
        for (int i = 0; i < urgentCount; i++) {
            if (weeklyGoalService.handleGoalProgress(userId, GoalActionType.USE_EXPIRING_INGREDIENT)) {
                expiringGoalAchieved = true;
            }
        }

        log.info("재료 소비 완료: userId={}, urgentCount={}, expiringGoalAchieved={}",
                userId, urgentCount, expiringGoalAchieved);

        return expiringGoalAchieved;
    }

    // AI 응답 에러 확인
    private void validateAiResponse(
            GeminiRecipeResponseDto response,
            List<String> dislikedIngredients) {

        if (response == null) {
            log.error("❌ AI 응답 자체가 null입니다.");
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }

        if (response.getIngredients() == null) {
            log.error("❌ ingredients가 null입니다.");
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }

        var ingredients = response.getIngredients();

        List<String> allowedUnits = List.of(
                "개", "팩", "봉지", "병", "묶음", "캔", "g", "ml", "티스푼", "테이블스푼"
        );

        // 1. additional_ingredients 검증
        if (ingredients.getAdditionalIngredients() != null) {
            for (var ing : ingredients.getAdditionalIngredients()) {

                if (ing.getDescription() != null) {
                    log.error("❌ additional_ingredients에 description 존재: name={}, description={}",
                            ing.getName(), ing.getDescription());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                if (ing.getQuantity() == null) {
                    log.error("❌ additional_ingredients quantity null: name={}", ing.getName());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                if (ing.getQuantity() <= 0) {
                    log.error("❌ additional_ingredients quantity <= 0: name={}, quantity={}",
                            ing.getName(), ing.getQuantity());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                if (!allowedUnits.contains(ing.getUnit())) {
                    log.error("❌ additional_ingredients 허용되지 않은 unit: name={}, unit={}",
                            ing.getName(), ing.getUnit());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }
            }
        }

        // 2. optional_ingredients 검증
        if (ingredients.getOptionalIngredients() != null) {
            for (var ing : ingredients.getOptionalIngredients()) {

                String desc = ing.getDescription();

                if (desc == null) {
                    log.error("❌ optional_ingredients description null: name={}", ing.getName());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                if (desc.isBlank()) {
                    log.error("❌ optional_ingredients description blank: name={}", ing.getName());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                desc = desc.trim();

                boolean validFormat =
                        desc.startsWith("이 재료는 ") &&
                                (desc.endsWith("로 대체 가능합니다")
                                        || desc.equals("이 재료는 생략 가능합니다"));

                if (ing.getQuantity() != null && ing.getQuantity() <= 0) {
                    log.error("❌ optional_ingredients quantity <= 0: name={}, quantity={}",
                            ing.getName(), ing.getQuantity());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }

                if (ing.getUnit() != null && !allowedUnits.contains(ing.getUnit())) {
                    log.error("❌ optional_ingredients 허용되지 않은 unit: name={}, unit={}",
                            ing.getName(), ing.getUnit());
                    throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
                }
            }
        }

        // 3. dislikedIngredients 검증
        if (dislikedIngredients != null && !dislikedIngredients.isEmpty()) {

            List<String> lowerDisliked = dislikedIngredients.stream()
                    .map(String::toLowerCase)
                    .toList();

            List<String> aiGeneratedIngredients = new ArrayList<>();

            // additional_ingredients
            if (ingredients.getAdditionalIngredients() != null) {
                ingredients.getAdditionalIngredients()
                        .forEach(i -> aiGeneratedIngredients.add(i.getName()));
            }

            // optional_ingredients
            if (ingredients.getOptionalIngredients() != null) {
                ingredients.getOptionalIngredients()
                        .forEach(i -> aiGeneratedIngredients.add(i.getName()));
            }

            for (String ingredientName : aiGeneratedIngredients) {

                String normalizedName = ingredientName.trim();

                for (String disliked : dislikedIngredients) {

                    if (disliked == null) continue;
                    String normalizedDisliked = disliked.trim();
                    if (normalizedName.equals(normalizedDisliked)) {
                        log.error("❌ disliked ingredient 포함 (AI 생성 재료): {}", normalizedName);
                        throw new AppException(ErrorCode.DISLIKED_INGREDIENT_INCLUDED);
                    }
                }
            }
        }

        log.info("✅ AI 응답 검증 통과");
    }

    // youtube_references(실제 유튜브 링크 결과)를 포함한 JSON을 저장
    private void saveAiMessageWithYoutubeReferences(
            AiSession session,
            GeminiRecipeResponseDto response,
            List<YoutubeReferenceDto> youtubeReferences,
            MessageType type,
            List<String> dislikedIngredients
    ) {
        try {

            // Gemini 응답을 JSON으로 변환
            ObjectNode root = objectMapper.valueToTree(response);

            // 레시피 생성 결과 저장
            JsonNode refsNode = objectMapper.valueToTree(youtubeReferences);
            root.set("youtube_references", refsNode);

            String json = objectMapper.writeValueAsString(root);

            AiMessage message = AiMessage.builder()
                    .session(session)
                    .role(Role.AI)
                    .messageType(type)
                    .content(json)
                    .build();

            aiMessageRepository.save(message);

        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI 메시지 저장 실패 (youtube 포함)", e);
            throw new AppException(ErrorCode.AI_SEARCH_FAILED);
        }
    }

    // 비선호 재료 리스트
    private List<String> getDislikedIngredients(Long userId) {
        return userRepository.findById(userId)
                .map(User::getDislikedIngredients)
                .orElse(List.of());
    }

    // 첫 레시피 채택 여부 조회
    private boolean grantFirstRecipeRewardIfEligible(Long userId) {
        User user = userReader.readById(userId);

        if (!user.isFirstRecipeReward()) {
            cookieService.updateCookie(userId, CookieLog.CookieLogType.ONBOARDING_RECIPE);
            user.markFirstRecipeRewarded();
            return true;
        }
        return false;
    }

    // 유저 메시지 저장 (랜덤 생성/재요청 공용)
    private void saveRandomUserMessage(AiSession session, MessageType type, List<Long> allIngredientIds) {
        try {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("type", type.name());
            payload.put("message", type.getDescription());
            payload.put("ingredients", allIngredientIds); // 전체 풀 (감사/디버깅용)
            String content = objectMapper.writeValueAsString(payload);
            AiMessage userMsg = AiMessage.userMessage(session, type, content);
            aiMessageRepository.save(userMsg);
            aiMessageRepository.flush();
        } catch (Exception e) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    // AI 호출 + 검증 결과를 함께 반환하기 위한 record
    private record RandomRecipeResult(GeminiRecipeResponseDto aiResponse, List<Long> selectedIds) {}

    // AI 응답의 user_ingredients에서 ingredientId 목록만 추출 (형식 검증만 수행, 개수/존재 여부는 검증하지 않음)
    private List<Long> extractSelectedIngredientIds(GeminiRecipeResponseDto aiResponse) {
        if (aiResponse.getIngredients() == null
                || aiResponse.getIngredients().getUserIngredients() == null) {
            log.error("❌ AI 응답에 user_ingredients가 없습니다.");
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }
        return aiResponse.getIngredients().getUserIngredients().stream()
                .map(GeminiRecipeResponseDto.UserIngredient::getIngredientId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    // AI가 선택한 ingredientId가 실제 보유 재료의 부분집합인지 검증 (할루시네이션 방지) — 재시도 대상 아님
    private void validateSelectedIngredientsExist(
            List<Long> selectedIds,
            List<UserIngredient> allUserIngredients) {

        java.util.Set<Long> validIds = allUserIngredients.stream()
                .map(UserIngredient::getIngredientId)
                .collect(Collectors.toSet());

        List<Long> invalidIds = selectedIds.stream()
                .filter(id -> !validIds.contains(id))
                .collect(Collectors.toList());

        if (!invalidIds.isEmpty()) {
            log.error("❌ AI가 존재하지 않는 ingredientId 선택. invalidIds={}, validIds={}",
                    invalidIds, validIds);
            throw new AppException(ErrorCode.AI_RANDOM_INGREDIENT_MISMATCH);
        }
    }

    /*
    AI 호출 + 검증 오케스트레이션 — 선택 개수가 부족하면 자동 재시도, 최대 시도 후에도 부족하면 에러
    재료 3개 미만이 나오는 경우가 흔치 않다는 전제하에 현재 구조가 전체 처리량 관점에서 더 안전하다고 판단
    실제 모니터링 기준 검토 필요
     */
    private RandomRecipeResult generateAndValidateRandomRecipe(
            String requestId,
            java.util.function.Supplier<GeminiRecipeResponseDto> aiCallSupplier,
            List<UserIngredient> allUserIngredients) {

        for (int attempt = 1; attempt <= RANDOM_SELECTION_MAX_ATTEMPTS; attempt++) {

            // 매 시도 진입 전 체크 (재시도 중간에 취소된 경우 바로 빠져나감)
            if (cancellationRegistry.isCancelled(requestId)) {
                throw new AppException(ErrorCode.AI_GENERATION_CANCELLED);
            }

            GeminiRecipeResponseDto aiResponse = aiCallSupplier.get();
            List<Long> selectedIds = extractSelectedIngredientIds(aiResponse);

            if (selectedIds.size() < RANDOM_MIN_SELECT_COUNT) {
                log.warn("⚠️ AI 선택 재료 개수 부족({}/{}). 재시도 {}/{}",
                        selectedIds.size(), RANDOM_MIN_SELECT_COUNT, attempt, RANDOM_SELECTION_MAX_ATTEMPTS);
                continue; // 개수 부족 → 다음 시도로 재호출
            }

            // 개수는 충족 → 할루시네이션 여부 검증 (실패 시 즉시 에러, 재시도 없음)
            validateSelectedIngredientsExist(selectedIds, allUserIngredients);

            return new RandomRecipeResult(aiResponse, selectedIds);
        }

        log.error("❌ AI가 {}회 시도 후에도 재료를 {}개 이상 선택하지 못했습니다.",
                RANDOM_SELECTION_MAX_ATTEMPTS, RANDOM_MIN_SELECT_COUNT);
        throw new AppException(ErrorCode.AI_RANDOM_SELECTION_INSUFFICIENT);
    }

    // 레시피의 steps에서 실제로 언급된 ingredientId 집합 추출 후 카운트
    private int countActuallyUsedIngredients(GeminiRecipeResponseDto aiResponse, List<Long> requestedIngredientIds) {
        return resolveValidatedUsedIngredientIds(aiResponse, requestedIngredientIds).size();
    }

    // 세 집합(steps 참조 id ∩ 응답 userIngredients ∩ 요청 재료 id)의 교집합 계산
    // requestedIngredientIds가 null이면(요청 시점 검증이 필요 없는 컨텍스트) 요청 id 제약 없이 계산
    private Set<Long> extractStepReferencedIngredientIds(GeminiRecipeResponseDto aiResponse) {
        if (aiResponse.getSteps() == null) return Set.of();
        return aiResponse.getSteps().stream()
                .filter(Objects::nonNull)
                .flatMap(step -> step.getUsedIngredientIds() == null
                        ? Stream.<Long>empty()
                        : step.getUsedIngredientIds().stream())
                .collect(Collectors.toSet());
    }
    private Set<Long> resolveValidatedUsedIngredientIds(
            GeminiRecipeResponseDto aiResponse,
            List<Long> requestedIngredientIds
    ) {

        List<GeminiRecipeResponseDto.Step> steps = aiResponse.getSteps();

        Set<Long> responseUserIngredientIds =
                (aiResponse.getIngredients() == null || aiResponse.getIngredients().getUserIngredients() == null)
                        ? Set.of()
                        : aiResponse.getIngredients().getUserIngredients().stream()
                        .map(GeminiRecipeResponseDto.UserIngredient::getIngredientId)
                        .collect(Collectors.toSet());

        // 레거시 판별: steps가 비어있지 않은데 모든 step이 usedIngredientIds 정보가 null인 경우
        boolean isLegacyRecipe = steps != null && !steps.isEmpty()
                && steps.stream().allMatch(GeminiRecipeResponseDto.Step::isLegacyFormat);

        Set<Long> validated;
        if (isLegacyRecipe) {
            // 레거시 fallback: step 단위 검증 불가 → 요청 재료 + 응답 userIngredients로 판단
            log.info("레거시 포맷 steps 감지, requestedIngredientIds 기반 fallback 적용");
            validated = responseUserIngredientIds;
        } else {
            Set<Long> stepIds = extractStepReferencedIngredientIds(aiResponse);
            validated = stepIds.stream()
                    .filter(responseUserIngredientIds::contains)
                    .collect(Collectors.toSet());
        }

        if (requestedIngredientIds != null) {
            Set<Long> requestedSet = new HashSet<>(requestedIngredientIds);
            validated = validated.stream()
                    .filter(requestedSet::contains)
                    .collect(Collectors.toSet());
        }

        return validated;
    }

}
