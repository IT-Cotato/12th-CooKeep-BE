package com.cookeep.cookeep.common.alert;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * 같은 에러가 반복될 때 알림을 묶는다.
 *
 * - 같은 에러의 기준(key)은 호출하는 쪽이 정한다 (로거 + 메시지 틀 + 예외 타입).
 * - 처음 발생하면 바로 보내고, 그 뒤 window 동안 같은 에러는 보내지 않고 수만 센다.
 * - window가 끝났을 때 센 수가 있으면 요약으로 한 번 알린다.
 *   예: 식물 스케줄러는 00:10 실행 한 번에 같은 ERROR가 30줄 찍히는데, 알림은 첫 건 1개 + 요약 1개가 된다.
 */
class ErrorAlertThrottle {

	record Summary(String label, int suppressed, Instant windowStart) {
	}

	private static final class Window {
		private final Instant start;
		private final String label;
		private int suppressed;

		private Window(Instant start, String label) {
			this.start = start;
			this.label = label;
		}
	}

	private final Duration window;
	private final int maxKeys;
	private final Clock clock;
	private final Map<String, Window> windows = new HashMap<>();
	// window가 끝난 항목이 drainExpired() 전에 새 발생으로 덮일 때, 그 요약을 잃지 않도록 보관
	private final List<Summary> pendingSummaries = new ArrayList<>();
	// 추적 중인 에러 종류가 maxKeys에 차서 보내지 못한 수 (메모리가 끝없이 늘지 않게 하는 안전장치)
	private int overflow;

	ErrorAlertThrottle(Duration window, int maxKeys, Clock clock) {
		this.window = window;
		this.maxKeys = maxKeys;
		this.clock = clock;
	}

	/**
	 * 처음 보는 에러(또는 window가 끝난 에러)면 enqueue로 알림을 대기열에 넣고,
	 * 넣는 데 성공했을 때만 window를 연다.
	 *
	 * 확인 → 넣기 → window 열기를 한 잠금 안에서 한다.
	 * - 넣기 전에 window를 열면, 대기열이 가득 차 버려진 알림을 "이미 보냈다"고 보고 5분간 묶어 버린다.
	 * - 확인과 window 열기 사이에 잠금이 풀리면, 같은 에러가 여러 스레드에서 동시에 날 때 첫 알림이 여러 건 나간다.
	 *
	 * @param enqueue 알림을 대기열에 넣고 성공 여부를 돌려준다 (막히지 않는 동작이어야 한다)
	 * @return 대기열에 넣었으면 true, 묶였거나 넣지 못했으면 false
	 */
	synchronized boolean tryAcquire(String key, String label, BooleanSupplier enqueue) {
		Instant now = clock.instant();
		Window current = windows.get(key);
		if (current != null && isOpen(current, now)) {
			current.suppressed++;
			return false;
		}
		if (current != null) {
			// window가 끝난 항목: 묶인 수가 있으면 요약으로 넘기고 정리한다
			if (current.suppressed > 0) {
				pendingSummaries.add(toSummary(current));
			}
			windows.remove(key);
		}
		if (windows.size() >= maxKeys) {
			overflow++;
			return false;
		}
		if (!enqueue.getAsBoolean()) {
			return false;
		}
		windows.put(key, new Window(now, label));
		return true;
	}

	/**
	 * window가 끝난 항목을 정리하고, 묶여서 보내지 않은 발생이 있던 항목의 요약을 돌려준다.
	 */
	synchronized List<Summary> drainExpired() {
		Instant now = clock.instant();
		List<Summary> summaries = new ArrayList<>(pendingSummaries);
		pendingSummaries.clear();
		Iterator<Window> it = windows.values().iterator();
		while (it.hasNext()) {
			Window w = it.next();
			if (!isOpen(w, now)) {
				if (w.suppressed > 0) {
					summaries.add(toSummary(w));
				}
				it.remove();
			}
		}
		return summaries;
	}

	/**
	 * 종료할 때 쓴다. window가 아직 열려 있어도 묶인 발생이 있는 항목은 모두 요약으로 돌려주고 비운다.
	 * (그대로 두면 종료와 함께 "같은 에러 N건 더"가 사라진다)
	 */
	synchronized List<Summary> drainAll() {
		List<Summary> summaries = new ArrayList<>(pendingSummaries);
		pendingSummaries.clear();
		for (Window w : windows.values()) {
			if (w.suppressed > 0) {
				summaries.add(toSummary(w));
			}
		}
		windows.clear();
		return summaries;
	}

	synchronized int drainOverflow() {
		int value = overflow;
		overflow = 0;
		return value;
	}

	private boolean isOpen(Window w, Instant now) {
		return now.isBefore(w.start.plus(window));
	}

	private Summary toSummary(Window w) {
		return new Summary(w.label, w.suppressed, w.start);
	}
}
