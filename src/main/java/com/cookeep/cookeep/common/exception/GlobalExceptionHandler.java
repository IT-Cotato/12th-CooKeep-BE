package com.cookeep.cookeep.common.exception;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.cookeep.cookeep.common.dto.ErrorResponse;
import com.cookeep.cookeep.common.logging.ExternalApiErrors;
import com.cookeep.cookeep.security.RefreshTokenCookieProvider;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;

import java.security.SignatureException;
import java.util.Map;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

	private final RefreshTokenCookieProvider refreshTokenCookieProvider;

	/**
	 * 요청 실패 로그 레벨 기준 (요청 경계에서 한 줄만 남긴다)
	 * - 5xx: 서버 쪽 문제로 사람이 봐야 하므로 ERROR (알림 대상)
	 * - 4xx: 클라이언트 요청 문제라 WARN
	 * - 그 외(예: 요청 취소 200): INFO
	 * 외부 API 실패 원인(상태코드, 응답 바디)은 각 서비스가 WARN으로 남기고, traceId로 이 줄과 묶어 본다.
	 */
	private void logRequestFailure(HttpStatusCode status, String code, String detail, HttpServletRequest request) {
		String format = "요청 실패 {} {} -> {} {} ({})";
		Object[] args = {request.getMethod(), request.getRequestURI(), status.value(), code, detail};
		if (status.is5xxServerError()) {
			log.error(format, args);
		} else if (status.is4xxClientError()) {
			log.warn(format, args);
		} else {
			log.info(format, args);
		}
	}

	@ExceptionHandler(AppException.class)
	public ResponseEntity<ErrorResponse> handleAppCustomException(AppException e, HttpServletRequest request) {
		logRequestFailure(e.getErrorCode().getHttpStatus(), e.getErrorCode().getCode(),
			e.getErrorCode().getMessage(), request);

		ErrorResponse errorResponse = (e.getErrors() == null)
			? ErrorResponse.of(e.getErrorCode(), request)
			: ErrorResponse.ofWithErrors(e.getErrorCode(), e.getErrors(), request);

		ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getErrorCode().getHttpStatus());
		if ("/api/auth/refresh".equals(request.getRequestURI())
			&& (e.getErrorCode() == ErrorCode.INVALID_REFRESH_TOKEN
				|| e.getErrorCode() == ErrorCode.REFRESH_TOKEN_REUSE_DETECTED)) {
			response.header(
				HttpHeaders.SET_COOKIE,
				refreshTokenCookieProvider.delete().toString()
			);
		}
		return response.body(errorResponse);
	}


	// JWT 토큰 관련 예외 처리
	// - JwtException: io.jsonwebtoken 라이브러리의 모든 JWT 예외
	// - AuthenticationException: Spring Security의 인증 예외
	@ExceptionHandler({
			JwtException.class,
			ExpiredJwtException.class,
			MalformedJwtException.class,
			SignatureException.class,
			UnsupportedJwtException.class,
			IllegalArgumentException.class
	})
	public ResponseEntity<ErrorResponse> handleAuthenticationException(
			Exception e, HttpServletRequest request) {
		logRequestFailure(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getCode(),
			"인증 에러: " + e.getMessage(), request);

		ErrorResponse errorResponse = ErrorResponse.of(ErrorCode.UNAUTHORIZED, request);
		return ResponseEntity
				.status(HttpStatus.UNAUTHORIZED)
				.body(errorResponse);
	}

	// Validation 실패 (필수값 누락, @Valid 검증 실패)
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ErrorResponse> handleValidationException(
		MethodArgumentNotValidException e, HttpServletRequest request) {

		logRequestFailure(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PARAMETER.getCode(),
			"Validation 에러: " + e.getBindingResult().getAllErrors().get(0).getDefaultMessage(), request);

		Map<String, String> errors = new java.util.LinkedHashMap<>();

		// 필드 에러
		for (org.springframework.validation.FieldError fe : e.getBindingResult().getFieldErrors()) {
			String msg = fe.getDefaultMessage(); // DTO 내 에러 메세지
			if (msg == null || msg.isBlank()) msg = "요청 값이 올바르지 않습니다."; // 메세지가 비어있을 경우 기본 문구
			// key와 value로 Map에 저장
			// ex) SignupRequestDTO의 이메일 에러일 경우 key: "email", value: "이메일은 필수 입력 값입니다."
			// 여러 필드에서 에러가 동시에 발생할 수 있으므로 Map 형태로 저장
			// 동일 필드의 중복 에러는 첫 번째만 유지됨
			errors.putIfAbsent(fe.getField(), msg);
		}

		// 글로벌 에러 (@PasswordMatch 같은 타입레벨)
		for (org.springframework.validation.ObjectError oe : e.getBindingResult().getGlobalErrors()) {
			String msg = oe.getDefaultMessage();
			if (msg == null || msg.isBlank()) msg = "요청 값이 올바르지 않습니다.";
			errors.putIfAbsent("_global", msg); // key를 _global로 처리
		}

		ErrorResponse errorResponse = ErrorResponse.ofValidation(
			ErrorCode.INVALID_PARAMETER,
			errors,
			request
		);

		return ResponseEntity.status(org.springframework.http.HttpStatus.BAD_REQUEST).body(errorResponse);
	}


	// JSON 파싱 실패 또는 ENUM 타입 불일치
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ErrorResponse> handleHttpMessageNotReadableException(
			HttpMessageNotReadableException e, HttpServletRequest request) {
		// ENUM 타입 에러인지 확인
		String message = e.getMessage();
		ErrorCode errorCode;

		if (message != null && message.contains("Unit")) {
			errorCode = ErrorCode.INVALID_UNIT_TYPE;
		} else if (message != null && message.contains("Storage")) {
			errorCode = ErrorCode.INVALID_STORAGE_TYPE;
		} else {
			errorCode = ErrorCode.BAD_REQUEST;
		}
		logRequestFailure(HttpStatus.BAD_REQUEST, errorCode.getCode(),
			"JSON 파싱 에러: " + ExternalApiErrors.sanitize(message), request);

		ErrorResponse errorResponse = ErrorResponse.of(errorCode, request);
		return ResponseEntity
				.status(HttpStatus.BAD_REQUEST)
				.body(errorResponse);
	}

	// 지원하지 않는 HTTP 메서드 (예: POST 전용 API에 GET)
	// 전용 핸들러가 없으면 아래 catch-all이 500 + ERROR로 처리해, 클라이언트 실수에도 알림이 울린다
	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ErrorResponse> handleMethodNotSupported(
			HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
		logRequestFailure(HttpStatus.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED.getCode(),
			e.getMessage(), request);

		ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
		// 405 응답에는 허용 메서드를 Allow 헤더로 알려야 한다 (RFC 9110)
		if (e.getSupportedHttpMethods() != null) {
			response.allow(e.getSupportedHttpMethods().toArray(new HttpMethod[0]));
		}
		return response.body(ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED, request));
	}

	// 매핑된 API도 정적 리소스도 없는 경로
	// 인증이 필요한 경로는 보안 필터에서 401로 먼저 막히므로, 주로 permitAll 경로(/api/auth/** 등)에서 발생한다
	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ErrorResponse> handleNoResourceFound(
			NoResourceFoundException e, HttpServletRequest request) {
		logRequestFailure(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND.getCode(), "존재하지 않는 경로", request);

		return ResponseEntity
				.status(HttpStatus.NOT_FOUND)
				.body(ErrorResponse.of(ErrorCode.NOT_FOUND, request));
	}

	// 처리되지 않은 모든 예외를 잡는 핸들러
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ErrorResponse> handleAllException(Exception e, HttpServletRequest request) {
		// 원인을 모르는 예외라 스택트레이스를 남기되, 발생 지점과 같은 로그 한 건으로 묶는다
		log.error("처리되지 않은 예외 {} {}", request.getMethod(), request.getRequestURI(), e);
		ErrorResponse errorResponse = ErrorResponse.of(
				ErrorCode.INTERNAL_SERVER_ERROR,
				request
		);
		return ResponseEntity
				.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(errorResponse);
	}
}