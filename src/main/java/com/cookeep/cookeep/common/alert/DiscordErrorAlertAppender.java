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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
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
	// 종료할 때 남은 알림을 보내는 데 쓰는 전체 시간.
	// docker stop은 SIGTERM 뒤 10초가 지나면 컨테이너를 강제 종료(SIGKILL)하므로,
	// 요청 마무리 등 다른 종료 작업 몫을 남기고 5초로 둔다. 이 안에 못 보낸 알림 수는 콘솔 로그로 남긴다.
	private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);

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
	// 종료 마감 시각(System.nanoTime 기준). 0이면 아직 종료 중이 아니다
	private volatile long shutdownDeadlineNanos;
	// stop()이 열어 429 재시도 대기 중인 워커를 깨운다
	private final CountDownLatch stopSignal = new CountDownLatch(1);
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

	/**
	 * 새 알림을 더 받지 않고, 대기열에 남은 알림·묶여 있던 요약·손실 수를 SHUTDOWN_TIMEOUT 안에 보낸다.
	 * 워커는 데몬 스레드라 여기서 기다리지 않으면 JVM 종료와 함께 남은 알림이 사라진다.
	 */
	@Override
	public void stop() {
		super.stop();
		if (worker == null) {
			return;
		}
		shutdownDeadlineNanos = System.nanoTime() + SHUTDOWN_TIMEOUT.toNanos();
		running = false;
		stopSignal.countDown();
		try {
			// 워커가 마감 시각에 맞춰 끝낸 마지막 전송을 정리할 여유를 조금 더 준다
			worker.join(SHUTDOWN_TIMEOUT.plusMillis(500).toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		if (worker.isAlive()) {
			// 마감 직전에 시작한 전송이 아직 응답을 기다리는 경우. 더 기다리지 않고 종료를 진행한다
			log.warn("Discord 알림 전송이 종료 대기 시간({}초) 안에 끝나지 않음", SHUTDOWN_TIMEOUT.toSeconds());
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
		// 종료로 넘어가는 중에 보내지 못한 메시지. 이미 대기열·묶음에서 꺼낸 것이라 여기서 들고 있다가 종료 처리에 넘긴다
		List<String> carryOver = new ArrayList<>();
		while (running) {
			try {
				List<String> batch = new ArrayList<>();
				String content = queue.poll(1, TimeUnit.SECONDS);
				if (content != null) {
					batch.add(withLossNotes(content));
				}
				for (ErrorAlertThrottle.Summary summary : throttle.drainExpired()) {
					batch.add(formatSummary(summary, false));
				}
				if (content == null) {
					// 손실 수를 실어 보낼 일반 알림이 없어도 따로 알린다 (0건이면 보내지 않음)
					String lossNote = lossNote();
					if (lossNote != null) {
						batch.add(lossNote);
					}
				}
				for (int i = 0; i < batch.size(); i++) {
					if (!send(batch.get(i)) && isStopping()) {
						carryOver.addAll(batch.subList(i, batch.size()));
						break;
					}
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (RuntimeException e) {
				log.warn("Discord 알림 처리 중 예외 - {}", e.getClass().getSimpleName());
			}
		}
		try {
			drainOnShutdown(carryOver);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (RuntimeException e) {
			log.warn("Discord 알림 종료 처리 중 예외 - {}", e.getClass().getSimpleName());
		}
	}

	/**
	 * 종료 시 남은 알림, 아직 묶여 있던 요약, 손실 수를 모아 보낸다.
	 * 마감 안에 끝내려고 여러 건을 Discord 메시지 길이 안에서 한 메시지로 합쳐 요청 수를 줄인다.
	 * 전송에 성공(2xx)하지 못한 메시지 수는 경고 로그로 남긴다.
	 */
	private void drainOnShutdown(List<String> carryOver) throws InterruptedException {
		List<String> parts = new ArrayList<>(carryOver);
		queue.drainTo(parts);
		for (ErrorAlertThrottle.Summary summary : throttle.drainAll()) {
			parts.add(formatSummary(summary, true));
		}
		String lossNote = lossNote();
		if (lossNote != null) {
			parts.add(lossNote);
		}
		if (parts.isEmpty()) {
			return;
		}

		List<String> messages = pack(parts);
		int sent = 0;
		for (String message : messages) {
			if (remainingUntilShutdown().isZero()) {
				break;
			}
			if (send(message)) {
				sent++;
			}
		}
		if (sent < messages.size()) {
			log.warn("종료 중 Discord 알림 메시지 {}개 중 {}개를 보내지 못함", messages.size(), messages.size() - sent);
		}
	}

	// 여러 알림을 "\n\n"으로 이어 MAX_CONTENT_LENGTH 안에서 최대한 한 메시지로 합친다
	static List<String> pack(List<String> parts) {
		List<String> messages = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		for (String part : parts) {
			if (current.length() > 0 && current.length() + 2 + part.length() > MAX_CONTENT_LENGTH) {
				messages.add(current.toString());
				current.setLength(0);
			}
			if (current.length() > 0) {
				current.append("\n\n");
			}
			current.append(part);
		}
		if (current.length() > 0) {
			messages.add(current.toString());
		}
		return messages;
	}

	// 대기열이 가득 찼거나 추적 한도를 넘어 보내지 못한 알림이 있으면 다음 알림에 적는다
	private String withLossNotes(String content) {
		String lossNote = lossNote();
		return lossNote == null ? content : content + "\n" + lossNote;
	}

	// 보내지 못한 알림 수를 꺼내 문구로 만든다. 0건이면 null
	private String lossNote() {
		long lost = dropped.getAndSet(0) + throttle.drainOverflow();
		return lost == 0 ? null : "⚠️ **[" + env + "]** 보내지 못한 알림 " + lost + "건 (대기열 초과)";
	}

	private boolean isStopping() {
		return shutdownDeadlineNanos != 0;
	}

	// 종료 중이면 마감까지 남은 시간, 아니면 null
	private Duration remainingUntilShutdown() {
		long deadline = shutdownDeadlineNanos;
		if (deadline == 0) {
			return null;
		}
		long left = deadline - System.nanoTime();
		return left <= 0 ? Duration.ZERO : Duration.ofNanos(left);
	}

	/**
	 * Discord로 보낸다. 2xx 응답을 받았을 때만 true.
	 * 실패하거나, 종료 마감 때문에 보내지 않았거나, 429 재시도를 마감 안에 할 수 없으면 false.
	 */
	private boolean send(String content) throws InterruptedException {
		String body = "{\"content\":\"" + escapeJson(content) + "\",\"allowed_mentions\":{\"parse\":[]}}";
		for (int attempt = 1; attempt <= 2; attempt++) {
			// 종료 중에는 마감까지 남은 시간보다 오래 기다리지 않는다
			Duration timeout = HTTP_TIMEOUT;
			Duration remaining = remainingUntilShutdown();
			if (remaining != null) {
				if (remaining.isZero()) {
					return false;
				}
				timeout = remaining.compareTo(HTTP_TIMEOUT) < 0 ? remaining : HTTP_TIMEOUT;
			}
			HttpRequest request = HttpRequest.newBuilder(webhookUri)
				.timeout(timeout)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
				.build();
			try {
				HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
				int status = response.statusCode();
				if (status / 100 == 2) {
					return true;
				}
				if (status == 429 && attempt == 1) {
					// Discord 웹훅 전송 한도에 걸리면 알려준 시간만큼(최대 10초) 기다렸다가 한 번 더 보낸다
					if (waitBeforeRetry(retryAfter(response))) {
						continue;
					}
					log.warn("Discord 알림 전송 실패 - status=429, 종료 대기 시간 안에 다시 보낼 수 없음");
					return false;
				}
				log.warn("Discord 알림 전송 실패 - status={}", status);
				return false;
			} catch (java.io.IOException e) {
				// 예외 메시지에 웹훅 URL이 섞일 수 있어 타입만 남긴다
				log.warn("Discord 알림 전송 실패 - {}", e.getClass().getSimpleName());
				return false;
			}
		}
		return false;
	}

	/**
	 * 429 뒤 다시 보내기 전에 기다린다. 다시 보내도 되면 true.
	 * 기다리는 도중 stop()이 불리면 바로 깨어나, 남은 대기가 종료 마감 안에 끝날 때만 마저 기다린다.
	 */
	private boolean waitBeforeRetry(Duration wait) throws InterruptedException {
		long waitEnd = System.nanoTime() + wait.toNanos();
		if (!isStopping() && !stopSignal.await(wait.toNanos(), TimeUnit.NANOSECONDS)) {
			return true; // 종료 없이 끝까지 기다림
		}
		long restOfWait = waitEnd - System.nanoTime();
		if (restOfWait <= 0) {
			return true;
		}
		Duration left = remainingUntilShutdown();
		if (left == null || restOfWait >= left.toNanos()) {
			return false;
		}
		TimeUnit.NANOSECONDS.sleep(restOfWait);
		return true;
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

	String formatSummary(ErrorAlertThrottle.Summary summary, boolean untilShutdown) {
		String period = untilShutdown
			? "부터 서버 종료 전까지"
			: "부터 " + Math.max(1, window.toMinutes()) + "분간";
		return truncate("🔁 **[" + env + "] 같은 에러 " + summary.suppressed() + "건 더** · "
			+ CLOCK_FORMAT.format(summary.windowStart()) + period + "\n"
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
