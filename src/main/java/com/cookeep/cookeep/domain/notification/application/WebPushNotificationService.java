package com.cookeep.cookeep.domain.notification.application;

import com.cookeep.cookeep.api.dto.response.WebPushSendResponseDto;
import com.cookeep.cookeep.domain.ingredient.useringredient.dao.UserIngredientRepository;
import com.cookeep.cookeep.domain.notification.dao.NotificationRepository;
import com.cookeep.cookeep.domain.notification.dao.WebPushSubscriptionRepository;
import com.cookeep.cookeep.domain.notification.entity.Notification;
import com.cookeep.cookeep.domain.notification.entity.NotificationType;
import com.cookeep.cookeep.domain.notification.entity.WebPushSubscription;
import com.cookeep.cookeep.domain.user.application.UserReader;
import com.cookeep.cookeep.domain.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.PushService;
import org.jose4j.json.internal.json_simple.JSONObject;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

// 웹 푸시 알림 전송
@Slf4j
@Service
@RequiredArgsConstructor
public class WebPushNotificationService {

    private final UserReader userReader;
    private final UserIngredientRepository userIngredientRepository;
    private final WebPushSubscriptionRepository webPushSubscriptionRepository;
    private final PushService pushService;
    private final NotificationRepository notificationRepository;

    // 유통기한 당일(D-0) 알림
    // 알림함은 마케팅 수신동의·푸시 설정·구독 상태와 무관하게 항상 적재하고,
    // 푸시는 푸시 토글(marketingPush)이 켜져 있을 때만 전송한다.
    public WebPushSendResponseDto sendExpirationAlert(Long userId) {

        User user = userReader.readById(userId);

        // 1. D-0 재료 존재 여부 확인 (알림 발생 조건)
        LocalDate today = LocalDate.now();
        boolean hasExpiringToday =
                userIngredientRepository.existsByUserIdAndExpirationDate(userId, today);

        if (!hasExpiringToday) {
            log.debug("유통기한 알림 미생성 - 만료 임박 재료 없음. userId={}", userId);
            return WebPushSendResponseDto.noExpiringIngredients();
        }

        // 2. 알림함 적재 + 푸시 전송
        return saveAndPush(user, NotificationType.EXPIRATION);
    }

    // 식물 상태(WILTING/FROZEN) 알림
    // 알림함은 항상 적재하고, 푸시는 푸시 토글(marketingPush)이 켜져 있을 때만 전송한다.
    public WebPushSendResponseDto sendPlantStatusAlert(Long userId, NotificationType type) {

        User user = userReader.readById(userId);

        return saveAndPush(user, type);
    }

    // --- 내부 메서드 ---

    // 1) 알림함 적재 → 2) 푸시 토글 확인 → 3) 구독 조회 → 4) 푸시 전송
    // 2~4 단계에서 중단되더라도 알림함 이력은 이미 저장된 상태로 유지된다.
    private WebPushSendResponseDto saveAndPush(User user, NotificationType type) {

        Long userId = user.getUserId();

        // 1. 알림함 적재 (항상)
        saveNotificationHistory(user, type);

        // 2. 푸시 토글 확인 (null은 OFF로 처리)
        if (!Boolean.TRUE.equals(user.getMarketingPush())) {
            log.debug("푸시 미전송 - 푸시 알림 OFF (알림함 적재 완료). userId={}, type={}", userId, type);
            return WebPushSendResponseDto.pushDisabled();
        }

        // 3. 구독 정보 조회
        List<WebPushSubscription> subscriptions =
                webPushSubscriptionRepository.findAllByUser_UserId(userId);

        if (subscriptions.isEmpty()) {
            log.debug("푸시 미전송 - 구독 정보 없음 (알림함 적재 완료). userId={}, type={}", userId, type);
            return WebPushSendResponseDto.noSubscription();
        }

        // 4. 페이로드 생성 및 구독별 전송 — 실제로 브라우저에 전달된 횟수를 반환
        String payload = buildPayload(type);
        int successCount = sendToSubscriptions(subscriptions, payload);

        log.info("웹 푸시 알림 전송 완료. userId={}, type={}, total={}, success={}",
                userId, type, subscriptions.size(), successCount);

        // 성공 횟수가 0이면 모든 구독이 만료됐거나 전송에 실패한 것 (알림함은 이미 적재됨)
        if (successCount == 0) {
            return WebPushSendResponseDto.allSubscriptionsExpired();
        }

        return WebPushSendResponseDto.sent(type);
    }

    // 알림 내용 생성
    private String buildPayload(NotificationType type) {
        JSONObject payload = new JSONObject();

        payload.put("title", type.getTitle());
        payload.put("body", type.getBody());
        payload.put("url", type.getUrl());
        payload.put("type", type.name());
        return payload.toString();
    }

    // 각 구독에 푸시 알림을 전송
    // 전송 실패 시 410 Gone / 404 Not Found 응답이면 만료 구독으로 판단하고 DB에서 삭제
    private int sendToSubscriptions(List<WebPushSubscription> subscriptions, String payload) {

        int successCount = 0;

        for (WebPushSubscription subscription : subscriptions) {
            try {
                nl.martijndwars.webpush.Notification notification =
                        new nl.martijndwars.webpush.Notification(
                            subscription.getEndpoint(),
                            subscription.getP256dh(),
                            subscription.getAuth(),
                            payload.getBytes()
                );

                int statusCode = pushService.send(notification).getStatusLine().getStatusCode();

                // 410 Gone 또는 404 Not Found : 만료된 구독 → 삭제
                if (statusCode == 410 || statusCode == 404) {
                    // 만료된 구독 → 삭제, 성공 카운트에 포함하지 않음
                    log.warn("만료된 구독 삭제. subscriptionId={}, statusCode={}",
                            subscription.getId(), statusCode);
                    webPushSubscriptionRepository.delete(subscription);

                } else if (statusCode >= 200 && statusCode < 300) {
                    // 2xx → 브라우저에 실제로 전달됨
                    successCount++;

                } else {
                    log.warn("웹 푸시 비정상 응답. subscriptionId={}, statusCode={}",
                            subscription.getId(), statusCode);
                }

            } catch (Exception e) {
                log.error("웹 푸시 전송 실패. subscriptionId={}, error={}",
                        subscription.getId(), e.getMessage());
                // 개별 구독 실패는 전체 흐름을 중단하지 않음
            }
        }
        return successCount;

    }

    // 알림함에 노출할 알림 이력 저장
    // 구독(기기) 수·푸시 전송 결과와 무관하게 유저 기준 알림함에는 한 건만 남김
    private void saveNotificationHistory(User user, NotificationType type) {
        Notification notification = Notification.builder()
                .user(user)
                .type(type)
                .title(type.getTitle())
                .body(type.getBody())
                .url(type.getUrl())
                .build();

        notificationRepository.save(notification);
    }

//    public void sendTestPush(Long userId) {
//
//        List<WebPushSubscription> subscriptions =
//                webPushSubscriptionRepository.findAllByUser_UserId(userId);
//
//        if (subscriptions.isEmpty()) {
//            log.warn("[TEST] 구독 없음 userId={}", userId);
//            return;
//        }
//
//        String payload = buildPayload(NotificationType.EXPIRATION);
//
//        int successCount = sendToSubscriptions(subscriptions, payload);
//
//        log.info("[TEST] 푸시 전송 완료 userId={}, success={}", userId, successCount);
//    }

}
