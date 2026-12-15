package com.cookeep.cookeep.api.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Schema(
        name = "UpdateMarketingConsentRequest",
        description = "마케팅 정보 수신 동의 변경 요청 DTO"
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class UpdateMarketingConsentDto {

    @Schema(
            description = "마케팅 정보 수신 동의 여부 (true: 동의, false: 미동의)",
            example = "true",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    @NotNull(message = "마케팅 정보 수신 동의 여부는 필수 입력 값입니다.")
    private Boolean marketingConsent;
}
