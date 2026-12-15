package com.cookeep.cookeep.domain.plant.application;

import com.cookeep.cookeep.domain.notification.application.WebPushNotificationService;
import com.cookeep.cookeep.domain.notification.entity.NotificationType;
import com.cookeep.cookeep.domain.plant.dao.UserPlantRepository;
import com.cookeep.cookeep.domain.plant.entity.PlantStatus;
import com.cookeep.cookeep.domain.user.dao.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserPlantSchedulerTest {

    @InjectMocks
    private UserPlantScheduler scheduler;

    @Mock
    private UserPlantRepository userPlantRepository;

    @Mock
    private UserPlantService userPlantService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private WebPushNotificationService webPushNotificationService;

    @Nested
    @DisplayName("sendDailyPlantStatusPush - 식물 상태 알림 스케줄러")
    class SendDailyPlantStatusPush {

        @Test
        @DisplayName("WILTING 유저에게는 PLANT_WILTING, FROZEN 유저에게는 PLANT_GROWTH_STOP 알림을 보낸다")
        void 상태별_알림타입_전송() {
            given(userRepository.findUserIdsByPlantStatusWithActivePlant(PlantStatus.WILTING))
                    .willReturn(List.of(1L, 2L));
            given(userRepository.findUserIdsByPlantStatusWithActivePlant(PlantStatus.FROZEN))
                    .willReturn(List.of(3L));

            scheduler.sendDailyPlantStatusPush();

            verify(webPushNotificationService).sendPlantStatusAlert(1L, NotificationType.PLANT_WILTING);
            verify(webPushNotificationService).sendPlantStatusAlert(2L, NotificationType.PLANT_WILTING);
            verify(webPushNotificationService).sendPlantStatusAlert(3L, NotificationType.PLANT_GROWTH_STOP);
            verifyNoMoreInteractions(webPushNotificationService);
        }

        @Test
        @DisplayName("대상 유저가 없으면 sendPlantStatusAlert를 호출하지 않는다")
        void 대상없음_호출안함() {
            given(userRepository.findUserIdsByPlantStatusWithActivePlant(any()))
                    .willReturn(List.of());

            scheduler.sendDailyPlantStatusPush();

            verify(webPushNotificationService, never()).sendPlantStatusAlert(anyLong(), any());
        }

        @Test
        @DisplayName("특정 유저 전송 중 예외가 발생해도 나머지 유저와 FROZEN 알림은 계속 전송한다")
        void 예외발생_나머지계속전송() {
            given(userRepository.findUserIdsByPlantStatusWithActivePlant(PlantStatus.WILTING))
                    .willReturn(List.of(1L, 2L));
            given(userRepository.findUserIdsByPlantStatusWithActivePlant(PlantStatus.FROZEN))
                    .willReturn(List.of(3L));
            doThrow(new RuntimeException("전송 실패"))
                    .when(webPushNotificationService).sendPlantStatusAlert(1L, NotificationType.PLANT_WILTING);

            scheduler.sendDailyPlantStatusPush();

            verify(webPushNotificationService).sendPlantStatusAlert(2L, NotificationType.PLANT_WILTING);
            verify(webPushNotificationService).sendPlantStatusAlert(3L, NotificationType.PLANT_GROWTH_STOP);
        }
    }
}
