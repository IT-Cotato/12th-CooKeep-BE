package com.cookeep.cookeep.common.alert;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.core.AppenderBase;
import com.cookeep.cookeep.common.logging.ExternalApiErrors;
import com.cookeep.cookeep.common.logging.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ERROR 로그를 Discord 웹훅으로 보낸다.
 *
 * - 요청 처리(5xx)뿐 아니라 스케줄러 등 백그라운드 ERROR도 알린다.
 * - 같은 에러(로거 + 메시지 틀 + 예외 타입)는 5분 동안 묶는다 ({@link ErrorAlertThrottle}).
 * - 전송은 별도 스레드 하나에서 한다. 로그를 찍은 요청 스레드는 기다리지 않고,
 *   대기열이 가득 차면 버리고 버린 수를 다음 알림에 붙인다.
 * - 알림 모듈 자신의 로그와 전송 스레드의 로그는 보내지 않는다 (전송 실패가 다시 알림이 되는 반복 방지).
 * - 웹훅 URL은 어떤 로그에도 남기지 않는다.
 */
public class DiscordErrorAlertAppender extends AppenderBase<ILoggingEvent> {

	private static final Logger log = LoggerFactory.getLogger(DiscordErrorAlertAppender.class);

	static final String WORKER_THREAD_NAME = "discord-error-alert";
	private static final String OWN_PACKAGE = DiscordErrorAlertAppender.class.getPackageName();
	private static final String APP_PACKAGE = "com.cookeep";

	private static final Duration DEFAULT_WINDOW = Duration.ofMinutes(5);
	private static final int MAX_TRACKED_ERRORS = 1000;
	private static final int QUEUE_CAPACITY = 100;
	// Discord 메시지 본문 상한은 2000자, 줄바꿈·마크다운 여유를 둔다
	private static final int MAX_CONTENT_LENGTH = 1900;
	private static final int MAX_EXCEPTION_MESSAGE_LENGTH = 300;
	private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
	private static final Duration MAX_RETRY_AFTER = Duration.ofSeconds(10);

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");
	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(KST);
	private static final DateTimeFormatter CLOCK_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(KST);

	private final URI webhookUri;
	private final String env;
	private final HttpClient httpClient;
	private final ErrorAlertThrottle throttle;
	private final Duration window;
	private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
	private final AtomicLong dropped = new AtomicLong();

	private volatile boolean running;
	private Thread worker;

	public DiscordErrorAlertAppender(URI webhookUri, String env) {
		this(webhookUri, env, DEFAULT_WINDOW, Clock.systemUTC());
	}

	DiscordErrorAlertAppender(URI webhookUri, String env, Duration window, Clock clock) {
		this.webhookUri = webhookUri;
		this.env = env;
		this.window = window;
		this.throttle = new ErrorAlertThrottle(window, MAX_TRACKED_ERRORS, clock);
		this.httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
	}

	@Override
	public void start() {
		running = true;
		worker = new Thread(this::runWorker, WORKER_THREAD_NAME);
		worker.setDaemon(true);
		worker.start();
		super.start();
	}

	@Override
	public void stop() {
		super.stop();
		running = false;
		if (worker != null) {
			try {
				// 남은 알림을 보낼 시간을 잠깐 준다 (종료 직전의 ERROR도 놓치지 않도록)
				worker.join(HTTP_TIMEOUT.toMillis());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	@Override
	protected void append(ILoggingEvent event) {
		try {
			if (!event.getLevel().isGreaterOrEqual(Level.ERROR) || isOwnEvent(event)) {
				return;
			}
			IThrowableProxy throwable = event.getThrowableProxy();
			String key = event.getLoggerName() + '|' + event.getMessage() + '|'
				+ (throwable == null ? "-" : throwable.getClassName());
			throttle.tryAcquire(key, label(event), () -> enqueue(event));
		} catch (RuntimeException e) {
			// 알림 실패가 로그를 찍은 쪽(요청 처리)에 영향을 주면 안 된다
			addError("Discord 알림 메시지 생성 실패", e);
		}
	}

	// 대기열이 가득 차면 기다리지 않고 버린 수만 센다 (다음 알림에 표시)
	private boolean enqueue(ILoggingEvent event) {
		if (queue.offer(format(event))) {
			return true;
		}
		dropped.incrementAndGet();
		return false;
	}

	private boolean isOwnEvent(ILoggingEvent event) {
		return event.getLoggerName().startsWith(OWN_PACKAGE)
			|| WORKER_THREAD_NAME.equals(event.getThreadName());
	}

	private void runWorker() {
		while (running || !queue.isEmpty()) {
			try {
				String content = queue.poll(1, TimeUnit.SECONDS);
				if (content != null) {
					send(withLossNotes(content));
				}
				for (ErrorAlertThrottle.Summary summary : throttle.drainExpired()) {
					send(formatSummary(summary));
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (RuntimeException e) {
				log.warn("Discord 알림 처리 중 예외 - {}", e.getClass().getSimpleName());
			}
		}
	}

	// 대기열이 가득 찼거나 추적 한도를 넘어 보내지 못한 알림이 있으면 다음 알림에 적는다
	private String withLossNotes(String content) {
		long lost = dropped.getAndSet(0) + throttle.drainOverflow();
		return lost == 0 ? content : content + "\n⚠️ 보내지 못한 알림 " + lost + "건 (대기열 초과)";
	}

	private void send(String content) throws InterruptedException {
		String body = "{\"content\":\"" + escapeJson(content) + "\",\"allowed_mentions\":{\"parse\":[]}}";
		HttpRequest request = HttpRequest.newBuilder(webhookUri)
			.timeout(HTTP_TIMEOUT)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
			.build();
		for (int attempt = 1; attempt <= 2; attempt++) {
			try {
				HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
				int status = response.statusCode();
				if (status / 100 == 2) {
					return;
				}
				if (status == 429 && attempt == 1) {
					// Discord 웹훅 전송 한도에 걸리면 알려준 시간만큼(최대 10초) 기다렸다가 한 번 더 보낸다
					Thread.sleep(retryAfter(response).toMillis());
					continue;
				}
				log.warn("Discord 알림 전송 실패 - status={}", status);
				return;
			} catch (java.io.IOException e) {
				// 예외 메시지에 웹훅 URL이 섞일 수 있어 타입만 남긴다
				log.warn("Discord 알림 전송 실패 - {}", e.getClass().getSimpleName());
				return;
			}
		}
	}

	private Duration retryAfter(HttpResponse<?> response) {
		try {
			double seconds = Double.parseDouble(response.headers().firstValue("Retry-After").orElse("1"));
			Duration wait = Duration.ofMillis((long) Math.ceil(seconds * 1000));
			return wait.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : wait;
		} catch (NumberFormatException e) {
			return Duration.ofSeconds(1);
		}
	}

	String format(ILoggingEvent event) {
		String traceId = event.getMDCPropertyMap().getOrDefault(TraceIdFilter.TRACE_ID_KEY, "-");
		StringBuilder sb = new StringBuilder()
			.append("🚨 **[").append(env).append("] ERROR** · ")
			.append(TIME_FORMAT.format(Instant.ofEpochMilli(event.getTimeStamp()))).append(" KST\n")
			.append("**위치** `").append(event.getLoggerName()).append("` (").append(event.getThreadName()).append(")\n")
			.append("**traceId** `").append(traceId).append("`\n")
			.append("```\n").append(codeSafe(ExternalApiErrors.sanitize(event.getFormattedMessage()))).append("\n```");

		IThrowableProxy throwable = event.getThrowableProxy();
		if (throwable != null) {
			sb.append("\n**예외** `").append(describe(throwable)).append('`');
			IThrowableProxy root = rootCause(throwable);
			if (root != throwable) {
				sb.append("\n**원인** `").append(describe(root)).append('`');
			}
			String appFrame = firstAppFrame(throwable);
			if (appFrame != null) {
				sb.append("\n**발생 지점** `").append(appFrame).append('`');
			}
		}
		return truncate(sb.toString());
	}

	String formatSummary(ErrorAlertThrottle.Summary summary) {
		long minutes = Math.max(1, window.toMinutes());
		return truncate("🔁 **[" + env + "] 같은 에러 " + summary.suppressed() + "건 더** · "
			+ CLOCK_FORMAT.format(summary.windowStart()) + "부터 " + minutes + "분간\n"
			+ "`" + summary.label() + "`");
	}

	private String label(ILoggingEvent event) {
		String logger = event.getLoggerName();
		String simpleName = logger.substring(logger.lastIndexOf('.') + 1);
		String template = ExternalApiErrors.sanitize(event.getMessage());
		String text = simpleName + ": " + template;
		return codeSafe(text.length() > 150 ? text.substring(0, 150) + "..." : text).replace('`', '\'');
	}

	private String describe(IThrowableProxy throwable) {
		String message = throwable.getMessage();
		if (message == null || message.isBlank()) {
			return throwable.getClassName();
		}
		String sanitized = ExternalApiErrors.sanitize(message);
		if (sanitized.length() > MAX_EXCEPTION_MESSAGE_LENGTH) {
			sanitized = sanitized.substring(0, MAX_EXCEPTION_MESSAGE_LENGTH) + "...";
		}
		return (throwable.getClassName() + ": " + sanitized).replace('`', '\'');
	}

	private IThrowableProxy rootCause(IThrowableProxy throwable) {
		IThrowableProxy current = throwable;
		// 순환 참조에 대비해 깊이를 제한한다
		for (int depth = 0; depth < 20 && current.getCause() != null; depth++) {
			current = current.getCause();
		}
		return current;
	}

	// 스택트레이스 중 우리 코드(com.cookeep)의 첫 줄. 원인 위치를 바로 찾게 한다
	private String firstAppFrame(IThrowableProxy throwable) {
		for (IThrowableProxy current = throwable; current != null; current = current.getCause()) {
			StackTraceElementProxy[] frames = current.getStackTraceElementProxyArray();
			if (frames == null) {
				continue;
			}
			for (StackTraceElementProxy frame : frames) {
				StackTraceElement element = frame.getStackTraceElement();
				if (element.getClassName().startsWith(APP_PACKAGE)) {
					return element.toString();
				}
			}
		}
		return null;
	}

	// 메시지에 ``` 가 들어 있으면 Discord 코드 블록이 깨지므로 바꿔 둔다
	private static String codeSafe(String text) {
		return text.replace("```", "'''");
	}

	private static String truncate(String content) {
		return content.length() > MAX_CONTENT_LENGTH
			? content.substring(0, MAX_CONTENT_LENGTH) + "\n...(잘림)"
			: content;
	}

	static String escapeJson(String text) {
		StringBuilder sb = new StringBuilder(text.length() + 16);
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			switch (c) {
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default -> {
					if (c < 0x20) {
						sb.append(String.format("\\u%04x", (int) c));
					} else {
						sb.append(c);
					}
				}
			}
		}
		return sb.toString();
	}
}
