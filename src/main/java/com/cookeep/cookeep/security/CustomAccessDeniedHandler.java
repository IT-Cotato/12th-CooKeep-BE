package com.cookeep.cookeep.security;

import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.cookeep.cookeep.common.dto.ErrorResponse;
import com.cookeep.cookeep.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomAccessDeniedHandler implements AccessDeniedHandler {
	// 인증은 되었으나 권한이 부족하여 접근이 거부될 때 403 응답을 반환하는 핸들러

	private final ObjectMapper objectMapper;

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
		AccessDeniedException accessDeniedException) throws IOException {

		ErrorCode errorCode = ErrorCode.FORBIDDEN;

		// 필터 단계에서 막힌 요청은 GlobalExceptionHandler까지 오지 않으므로 여기서 한 줄 남긴다 (4xx라 WARN)
		log.warn("요청 실패 {} {} -> {} {} (권한 거부: {})", request.getMethod(), request.getRequestURI(),
			errorCode.getHttpStatus().value(), errorCode.getCode(), accessDeniedException.getMessage());

		ErrorResponse body = ErrorResponse.of(errorCode, request);

		response.setStatus(errorCode.getHttpStatus().value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(objectMapper.writeValueAsString(body));
	}
}
