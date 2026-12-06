package com.cookeep.cookeep.domain.recipe.application;

import com.cookeep.cookeep.common.exception.AppException;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.cookeep.cookeep.common.logging.ExternalApiErrors;
import com.cookeep.cookeep.domain.recipe.dto.GeminiRecipeRequestDto;
import com.cookeep.cookeep.domain.recipe.dto.GeminiRecipeResponseDto;
import com.cookeep.cookeep.domain.recipe.dto.IngredientDetailDto;
import com.cookeep.cookeep.domain.recipe.entity.Difficulty;
import com.cookeep.cookeep.domain.recipe.entity.Feature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class GeminiService {

    @Value("${google.gemini.api-key}")
    private String apiKey;

    @Value("${google.gemini.model}")
    private String model;

    private final WebClient webClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final int RANDOM_MIN_SELECT_COUNT = RandomRecipePolicy.RANDOM_MIN_SELECT_COUNT;

    // 공통 WebClient 호출 로직
    private Mono<GeminiRecipeResponseDto> callGeminiApi(String prompt, GeminiRecipeRequestDto requestBody) {
        log.info("Gemini 요청 시작 - model={}, promptLength={}", model, prompt.length());
        log.debug("Prompt 내용 = \n{}", prompt);
        long startedAt = System.currentTimeMillis();

        return webClient.post()
                .uri(uriBuilder -> uriBuilder
                        .scheme("https")
                        .host("generativelanguage.googleapis.com")
                        .path("/v1beta/models/{model}:generateContent")
                        .queryParam("key", apiKey)
                        .build(model)
                )
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                // 4xx/5xx는 기본 WebClientResponseException으로 받는다 (상태코드와 응답 바디가 함께 담김)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(120))
                .retryWhen(
                        Retry.backoff(3, Duration.ofSeconds(2))
                                .maxBackoff(Duration.ofSeconds(5))
                                .filter(this::isRetryableError)
                                // 재시도를 다 써도 RetryExhaustedException으로 감싸지 않고 원래 예외(5xx, 타임아웃)를 그대로 던진다.
                                // 감싸면 아래 onErrorMap(WebClientResponseException)에 걸리지 않아 상태코드·바디 대신 스택트레이스가 찍힌다.
                                .onRetryExhaustedThrow((spec, signal) -> signal.failure())
                                .doBeforeRetry(retrySignal ->
                                        log.warn("Gemini 재시도 중 - attempt={}, cause={}",
                                                retrySignal.totalRetries() + 1,
                                                ExternalApiErrors.describe(retrySignal.failure()))
                                )
                ).doOnNext(response -> {
                    log.info("Gemini 응답 수신 - {}ms", System.currentTimeMillis() - startedAt);
                    log.debug("Gemini raw response = {}", response);
                })
                .map(this::parseResponse) // 여기서 AppException(파싱/검증 실패)이 던져지면 그대로 아래 onErrorMap을 타지 않고 통과함
                .onErrorMap(WebClientResponseException.class, this::mapWebClientError)
                .onErrorMap(
                        ex -> !(ex instanceof AppException), // 이미 AppException으로 매핑된 건 다시 감싸지 않음
                        ex -> {
                            if (ex instanceof TimeoutException || ex instanceof WebClientRequestException) {
                                // 원인이 분명한 타임아웃·네트워크 오류는 스택트레이스 없이 한 줄로
                                log.warn("Gemini API 호출 실패 - {}", ExternalApiErrors.describe(ex));
                            } else {
                                log.warn("Gemini API 호출 중 예상치 못한 예외", ex);
                            }
                            return new AppException(ErrorCode.AI_SERVER_FAILED);
                        }
                )
                // 요청 스레드의 MDC(traceId)를 Reactor 컨텍스트로 넘겨, Netty 스레드에서 찍히는 로그에도 traceId가 붙게 한다
                .contextCapture();
    }

    // 외부 API 실패 원인(상태코드 + 응답 바디)은 여기서 WARN 한 줄로 남기고,
    // 요청 실패 자체의 ERROR는 GlobalExceptionHandler가 요청 경계에서 한 번만 남긴다.
    private Throwable mapWebClientError(WebClientResponseException e) {
        int status = e.getStatusCode().value();
        log.warn("Gemini API 호출 실패 - {}", ExternalApiErrors.describe(e));
        if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
            return new AppException(ErrorCode.AI_RATE_LIMIT_EXCEEDED);
        }
        if (status == HttpStatus.PAYMENT_REQUIRED.value()) {
            // 구글은 402에도 status 문자열을 RESOURCE_EXHAUSTED(429와 동일)로 보내므로 HTTP 코드로 구분한다
            return new AppException(ErrorCode.AI_PAYMENT_REQUIRED);
        }
        return new AppException(ErrorCode.AI_SERVER_FAILED);
    }

    // 일반 신규
    public CompletableFuture<GeminiRecipeResponseDto> generateRecipe(
            List<IngredientDetailDto> ingredients,
            Feature feature,
            List<String> dislikedIngredients) {
        return generateRecipeByPromptAsync(buildPrompt(ingredients, feature, List.of(), dislikedIngredients));
    }

    private CompletableFuture<GeminiRecipeResponseDto> generateRecipeByPromptAsync(String prompt) {
        return callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt)).toFuture();
    }

    private CompletableFuture<GeminiRecipeResponseDto> generateRecipeByPromptAsync(String prompt, Integer minUserIngredients) {
        return callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt, minUserIngredients)).toFuture();
    }

    // 일반 재요청
    public CompletableFuture<GeminiRecipeResponseDto> generateRecipeWithExclusion(
            List<IngredientDetailDto> ingredients,
            Feature feature,
            List<String> excludedTitles,
            List<String> dislikedIngredients
    ) {
        log.info("[일반 재요청] excludedTitles size={}, values={}",
                excludedTitles == null ? null : excludedTitles.size(), excludedTitles);
        String prompt = buildPrompt(ingredients, feature, excludedTitles, dislikedIngredients);
        return callWithDuplicateTitleCheck(
                () -> callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt)),
                excludedTitles
        ).toFuture();
    }

    // 랜덤 신규
    public CompletableFuture<GeminiRecipeResponseDto> generateRandomRecipe(
            List<IngredientDetailDto> allIngredients,
            List<String> dislikedIngredients) {
        String prompt = buildRandomPrompt(allIngredients, dislikedIngredients, List.of());
        return generateRecipeByPromptAsync(prompt, RANDOM_MIN_SELECT_COUNT);
    }

    // 랜덤 재요청
    public CompletableFuture<GeminiRecipeResponseDto> generateRandomRecipeWithExclusion(
            List<IngredientDetailDto> allIngredients,
            List<String> dislikedIngredients,
            List<String> excludedTitles) {
        log.info("[랜덤 재요청] excludedTitles size={}, values={}",
                excludedTitles == null ? null : excludedTitles.size(), excludedTitles);
        String prompt = buildRandomPrompt(allIngredients, dislikedIngredients, excludedTitles);
        return callWithDuplicateTitleCheck(
                () -> callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt, RANDOM_MIN_SELECT_COUNT)),
                excludedTitles
        ).toFuture();
    }

//    // 레시피 생성
//    public GeminiRecipeResponseDto generateRecipeByPrompt(String prompt) {
//        return callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt));
//    }
//
//    // 랜덤레시피 프롬프트
//    public GeminiRecipeResponseDto generateRecipeByPrompt(String prompt, Integer minUserIngredients) {
//
//        return callGeminiApi(prompt, GeminiRecipeRequestDto.from(prompt, minUserIngredients));
//    }

    // Gemini 응답 파싱 (DTO에 맞게)
    private GeminiRecipeResponseDto parseResponse(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);

            JsonNode textNode = root
                    .path("candidates").path(0)
                    .path("content").path("parts").path(0)
                    .path("text");

            if (textNode.isMissingNode() || textNode.isNull()) {
                throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
            }

            // 펜스가 있으면 제거 (에러 방지)
            String rawText = textNode.asText().trim();
            if (rawText.startsWith("```")) {
                rawText = rawText
                        .replaceAll("```json\\n?", "")
                        .replaceAll("\\n?```", "")
                        .trim();
            }

            log.debug("[Gemini Parsed JSON]\n{}", rawText);

            GeminiRecipeResponseDto result = objectMapper.readValue(rawText, GeminiRecipeResponseDto.class);

            // 필수 필드 검증
            validateRecipeResponse(result);

            return result;

        } catch (AppException e) {
            // 형식 검증 실패(텍스트 없음, 필수 필드 누락)도 Gemini가 실제로 보낸 내용을 남긴다
            // (응답 전문은 DEBUG라 운영에서는 이 로그가 유일한 단서)
            log.warn("Gemini 응답 검증 실패 - {}, response={}",
                    e.getErrorCode().getCode(), ExternalApiErrors.sanitize(responseBody));
            throw e;
        } catch (Exception e) {
            // 파싱 실패 원인은 스택트레이스보다 실제 응답 내용이 중요하므로 응답 앞부분을 함께 남긴다
            log.warn("Gemini 응답 파싱 실패 - {}, response={}",
                    ExternalApiErrors.describe(e), ExternalApiErrors.sanitize(responseBody));
            throw new AppException(ErrorCode.AI_RESPONSE_PARSE_FAILED);
        }
    }

    private void validateRecipeResponse(GeminiRecipeResponseDto response) {
        if (response.getTitle() == null || response.getTitle().isBlank()) {
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }
        if (response.getIngredients() == null) {
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }
        if (response.getSteps() == null || response.getSteps().isEmpty()) {
            throw new AppException(ErrorCode.AI_RESPONSE_INVALID_FORMAT);
        }
    }

    // 일반 프롬프트 생성
    private String buildPrompt(
            List<IngredientDetailDto> ingredients,
            //Difficulty difficulty,
            Feature feature,
            List<String> excludedTitles,
            List<String> dislikedIngredients) {

        // 재료 리스트 (이름 + 단위만)
        String ingredientsJson = ingredients.stream()
                .map(i -> String.format(
                        "{\"ingredientId\":%d,\"name\":\"%s\",\"unit\":\"%s\"}",
                        i.getIngredientId(), i.getName(), i.getUnit()))
                .collect(Collectors.joining(",", "[", "]"));

        // 레시피 재요청 시 이전 요리 제외 (첫 요청은 제외)
        String exclusionBlock = buildExclusionBlock(excludedTitles);

        // 못 먹는 재료 제외
        String dislikedBlock = (dislikedIngredients == null || dislikedIngredients.isEmpty()) ? "" :
                "\n[절대 사용 금지 재료]\n" +
                        dislikedIngredients.stream().map(t -> "- " + t).collect(Collectors.joining("\n")) +
                        "\n위 재료는 additional_ingredients, optional_ingredients 어디에도 절대 포함하지 마세요.\n";

        // feature가 ANY(아무거나)이면 종류 제한 없음, 그 외엔 해당 종류로 제한
        String featureBlock = (feature == null || feature == Feature.ANY)
                ? "\n[요리 종류] 제한 없음 (어떤 종류의 요리도 추천 가능)\n"
                : "\n[요리 종류] " + feature.getDisplayName() + " 종류의 레시피를 추천하세요.\n";

        return "당신은 요리 레시피 전문가입니다.\n\n" +
                featureBlock +
                exclusionBlock + dislikedBlock +
                "\n[재료 구성 규칙]\n" +
                // 규칙 1: user_ingredients — 원본 데이터 그대로 사용
                "1. user_ingredients의 ingredientId, name, unit은 아래 데이터 값 그대로 사용하세요. quantity는 0보다 큰 양수로 생성하세요.\n" +
                // 규칙 2: additional_ingredients — 레시피에 필요한 추가 재료 (필수/선택/대체 포함)
                "2. additional_ingredients는 레시피에 필요한 추가 재료 목록입니다. 필수 재료뿐 아니라 없어도 되는 재료나 다른 재료로 대체 가능한 재료도 모두 이 목록에 먼저 추가하세요.\n" +
                // 규칙 3: optional_ingredients — additional_ingredients에서만 선택
                "3. optional_ingredients는 additional_ingredients에 이미 추가한 재료 중 일부를 선택해서 '생략 가능' 또는 '대체 가능' 여부를 표시하는 목록입니다. " +
                "additional_ingredients에 없는 새로운 재료를 이 목록에 추가하는 것은 절대 금지합니다. " +
                "description은 \"이 재료는 [대체재료]로 대체 가능합니다\" 또는 \"이 재료는 생략 가능합니다\" 중 하나로만 작성하세요.\n" +
                "4. youtube_search_queries는 한국어 검색어 1~3개를 작성하세요.\n" +
                "5. steps는 각 단계를 {\"content\": \"조리 설명\", \"usedIngredientIds\": [...]} 형식으로 작성하세요. " +
                "usedIngredientIds에는 해당 단계에서 실제로 사용하는 user_ingredients의 ingredientId만 포함하세요. " +
                "레시피에서 전혀 쓰이지 않는 user_ingredients가 있다면 어떤 step의 usedIngredientIds에도 포함하지 마세요.\n\n" +
                "[user_ingredients]\n" +
                ingredientsJson + "\n";
    }

    // 랜덤 프롬프트생성
    private String buildRandomPrompt(
            List<IngredientDetailDto> allIngredients,
            List<String> dislikedIngredients,
            List<String> excludedTitles) {

        String ingredientsJson = allIngredients.stream()
                .map(i -> String.format(
                        "{\"ingredientId\":%d,\"name\":\"%s\",\"unit\":\"%s\"}",
                        i.getIngredientId(), i.getName(), i.getUnit()))
                .collect(Collectors.joining(",", "[", "]"));

        String exclusionBlock = buildExclusionBlock(excludedTitles);

        String dislikedBlock = (dislikedIngredients == null || dislikedIngredients.isEmpty()) ? "" :
                "\n[절대 사용 금지 재료]\n" +
                        dislikedIngredients.stream().map(t -> "- " + t).collect(Collectors.joining("\n")) +
                        "\n위 재료는 additional_ingredients, optional_ingredients 어디에도 절대 포함하지 마세요.\n";

        return "당신은 요리 레시피 전문가입니다.\n\n" +
                "[요리 종류] 제한 없음 (어떤 종류의 요리도 추천 가능)\n" +
                exclusionBlock + dislikedBlock +
                "\n[재료 선택 규칙]\n" +
                "1. 아래 전체 보유 재료 목록 중에서 서로 조합이 좋은 재료를 최소 " + RANDOM_MIN_SELECT_COUNT + "개 이상 선택하세요.\n" +
                "2. 선택한 재료의 ingredientId, name, unit은 반드시 아래 데이터 값 그대로 사용하세요. 목록에 없는 재료를 만들어내지 마세요.\n" +
                "3. additional_ingredients는 레시피에 필요한 추가 재료 목록입니다. 필수 재료뿐 아니라 없어도 되는 재료나 다른 재료로 대체 가능한 재료도 모두 이 목록에 먼저 추가하세요.\n" +
                // 규칙 3: optional_ingredients — additional_ingredients에서만 선택
                "4. optional_ingredients는 additional_ingredients에 이미 추가한 재료 중 일부를 선택해서 '생략 가능' 또는 '대체 가능' 여부를 표시하는 목록입니다. " +
                "additional_ingredients에 없는 새로운 재료를 이 목록에 추가하는 것은 절대 금지합니다. " +
                "description은 \"이 재료는 [대체재료]로 대체 가능합니다\" 또는 \"이 재료는 생략 가능합니다\" 중 하나로만 작성하세요.\n" +
                "5. youtube_search_queries는 한국어 검색어 1~3개를 작성하세요.\n" +
                "6. steps는 각 단계를 {\"content\": \"조리 설명\", \"usedIngredientIds\": [...]} 형식으로 작성하세요. " +
                "usedIngredientIds에는 해당 단계에서 실제로 사용하는 user_ingredients의 ingredientId만 포함하세요. " +
                "레시피에서 전혀 쓰이지 않는 user_ingredients가 있다면 어떤 step의 usedIngredientIds에도 포함하지 마세요.\n\n" +
                "[user_ingredients]\n" +
                ingredientsJson + "\n";

    }

    // 재요청 시 이전 요리 제외 블록 (일반/랜덤 공용)
    private String buildExclusionBlock(List<String> excludedTitles) {
        if (excludedTitles == null || excludedTitles.isEmpty()) {
            return "";
        }
        return "\n[제외할 요리 - 이미 추천한 요리]\n" +
                excludedTitles.stream().map(t -> "- " + t).collect(Collectors.joining("\n")) +
                "\n아래 규칙을 반드시 지키세요.\n" +
                "- 위 목록과 같은 이름의 요리는 절대 추천하지 마세요.\n" +
                "- 이름만 바꾸거나, 면·밥 종류나 부재료 일부만 바꾼 변형도 같은 요리로 간주하여 금지합니다. " +
                "(예: 볶음우동 → 볶음면, 야끼소바, 볶음짬뽕은 모두 금지)\n" +
                "- 위 요리들과 비교해 조리법(볶음, 국·찌개, 조림, 구이, 찜, 무침, 전 등)이나 " +
                "주식 베이스(면, 밥, 빵 등) 중 최소 하나는 다른 요리를 추천하세요.\n";
    }

    private boolean isRetryableError(Throwable e) {
        if (e instanceof TimeoutException) {
            return true;
        }
        if (e instanceof WebClientResponseException webEx) {
            return webEx.getStatusCode().is5xxServerError();
        }
        return false;
    }

    // 제목 중복 시 1회만 재호출. 재시도 결과도 중복이면 그대로 반환. 2차 호출 실패 시 1차 결과 반환.
    private Mono<GeminiRecipeResponseDto> callWithDuplicateTitleCheck(
            Supplier<Mono<GeminiRecipeResponseDto>> call,
            List<String> excludedTitles) {

        if (excludedTitles == null || excludedTitles.isEmpty()) {
            return call.get();
        }

        return call.get().flatMap(first -> {
            if (!isDuplicateTitle(first.getTitle(), excludedTitles)) {
                log.info("✅ 제목 중복 검사 통과");
                return Mono.just(first);
            }
            log.warn("중복 레시피 제목 감지, 1회 재시도 - title={}, excludedTitles={}",
                    first.getTitle(), excludedTitles);

            return call.get()
                    .doOnNext(second -> {
                        if (isDuplicateTitle(second.getTitle(), excludedTitles)) {
                            log.warn("재시도 후에도 중복 제목 - title={}, 그대로 반환", second.getTitle());
                        }
                    })
                    // 2차 호출이 실패 시 1차 응답으로 대신 응답
                    .onErrorResume(e -> {
                        log.warn("중복 재시도 호출 실패, 1차 응답 반환 - title={}, cause={}",
                                first.getTitle(), ExternalApiErrors.describe(e));
                        return Mono.just(first);
                    });
        });
    }

    private boolean isDuplicateTitle(String title, List<String> excludedTitles) {
        String target = normalizeTitle(title);
        return excludedTitles.stream()
                .map(this::normalizeTitle)
                .anyMatch(target::equals);
    }

    // 공백 처리
    private String normalizeTitle(String title) {
        return title == null ? "" : title.replaceAll("\\s+", "").toLowerCase();
    }
}
