package com.cookeep.cookeep.common.alert;

import ch.qos.logback.classic.LoggerContext;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;

/**
 * 웹훅 URL이 설정된 환경(운영·dev)에서만 Discord 에러 알림 appender를 root 로거에 붙인다.
 * URL이 비어 있으면(로컬 기본값) 아무것도 하지 않는다.
 *
 * 로그 설정 파일(logback-spring.xml)을 새로 만들지 않고 코드로 붙이는 이유:
 * 지금은 Spring Boot 기본 로그 설정을 쓰고 있어, 설정 파일을 만들면 기본 콘솔 설정까지 다시 써야 한다.
 */
@Slf4j
@Component
public class DiscordErrorAlertRegistrar {

	private static final String APPENDER_NAME = "DISCORD_ERROR_ALERT";

	private final String webhookUrl;
	private final String env;
	private DiscordErrorAlertAppender appender;

	public DiscordErrorAlertRegistrar(
		@Value("${alert.discord.webhook-url:}") String webhookUrl,
		@Value("${alert.env:local}") String env
	) {
		this.webhookUrl = webhookUrl;
		this.env = env;
	}

	@PostConstruct
	void register() {
		if (webhookUrl == null || webhookUrl.isBlank()) {
			log.info("Discord 에러 알림 꺼짐 (웹훅 URL 없음)");
			return;
		}
		URI uri;
		try {
			uri = URI.create(webhookUrl.trim());
		} catch (IllegalArgumentException e) {
			log.warn("Discord 에러 알림 꺼짐 (웹훅 URL 형식 오류)");
			return;
		}
		if (!"https".equalsIgnoreCase(uri.getScheme())) {
			log.warn("Discord 에러 알림 꺼짐 (웹훅 URL이 https가 아님)");
			return;
		}
		ILoggerFactory factory = LoggerFactory.getILoggerFactory();
		if (!(factory instanceof LoggerContext context)) {
			log.warn("Discord 에러 알림 꺼짐 (Logback이 아님)");
			return;
		}

		appender = new DiscordErrorAlertAppender(uri, env);
		appender.setContext(context);
		appender.setName(APPENDER_NAME);
		appender.start();
		context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).addAppender(appender);
		log.info("Discord 에러 알림 켜짐 (env={})", env);
	}

	@PreDestroy
	void unregister() {
		if (appender == null) {
			return;
		}
		LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
		context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(appender);
		appender.stop();
	}
}
