package com.cookeep.cookeep.common.logging;

import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.regex.Pattern;

/**
 * 외부 API(Gemini, YouTube 등) 호출 실패를 로그 한 줄로 요약한다.
 *
 * - 스택트레이스 대신 예외 타입, HTTP 상태코드, 응답 바디를 남겨 원인을 로그만으로 알 수 있게 한다.
 *   (예: Gemini 402의 "Your prepayment credits are depleted")
 * - API 키가 URL 쿼리(key=...)로 전달되므로, 혹시 메시지나 바디에 섞여도 마스킹한다.
 */
public final class ExternalApiErrors {

    private static final int MAX_BODY_LENGTH = 500;
    private static final Pattern API_KEY_PATTERN = Pattern.compile("(?i)(key=)[^&\\s\"']+");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    private ExternalApiErrors() {
    }

    public static String describe(Throwable e) {
        if (e instanceof WebClientResponseException wcre) {
            return e.getClass().getSimpleName()
                    + " status=" + wcre.getStatusCode().value()
                    + " body=" + sanitize(wcre.getResponseBodyAsString());
        }
        String message = e.getMessage();
        return message == null
                ? e.getClass().getSimpleName()
                : e.getClass().getSimpleName() + ": " + sanitize(message);
    }

    public static String sanitize(String text) {
        if (text == null || text.isBlank()) {
            return "(empty)";
        }
        String oneLine = WHITESPACE_PATTERN.matcher(text).replaceAll(" ").trim();
        String masked = API_KEY_PATTERN.matcher(oneLine).replaceAll("$1***");
        return masked.length() > MAX_BODY_LENGTH
                ? masked.substring(0, MAX_BODY_LENGTH) + "...(truncated)"
                : masked;
    }
}
