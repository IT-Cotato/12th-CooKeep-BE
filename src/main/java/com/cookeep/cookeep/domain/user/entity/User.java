package com.cookeep.cookeep.domain.user.entity;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import com.cookeep.cookeep.domain.plant.entity.PlantStatus;
import com.cookeep.cookeep.domain.plant.entity.UserPlant;
import jakarta.persistence.*;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import com.cookeep.cookeep.common.entity.BaseEntity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@EntityListeners(AuditingEntityListener.class)
@Table(name = "Users")
public class User extends BaseEntity {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long userId;

	@Column(length = 10, nullable = false, unique = true)
	private String nickname;

	// 소셜 로그인은 전화번호를 수집하지 않으므로 nullable
	// 전화번호는 010으로 시작하는 11자리 숫자여야 함
	@Pattern(regexp = "^010\\d{8}$")
	@Column(length = 15, unique = true)
	private String phoneNumber;

	@Email
	@Column(length = 255, nullable = false, unique = true)
	private String email;

	@Column(length = 255)
	private String password;

	/**
	 마케팅 정보 수신 동의 (마수동)
	 - 추후 마케팅성(광고성) 알림을 발송할 때만 참조하는 값
	 - 정보성 푸시 알림·알림함·유통기한 팝업에는 영향을 주지 않음
	 - 소셜 로그인 회원은 회원가입 및 로그인 완료 후에 약관 동의 페이지로 넘어가므로 nullable로 둠
	 null: 아직 선택하지 않음 (소셜 로그인 직후, 약관 동의 전)
	 true: 동의, false: 미동의
	 */
	private Boolean marketingConsent;

	// 소셜 로그인은 가입 완료 이후에 설정하므로 setter 필요
	public void setMarketingConsent(Boolean marketingConsent) {
		this.marketingConsent = marketingConsent;
	}

	/**
	 PUSH 수신 동의 (설정 화면의 푸시 알림 토글)
	 - 정보성 푸시 알림(유통기한 임박, 식물 상태)의 발송 여부를 결정하는 값
	 - false여도 알림함에는 알림이 적재됨
	 - 마케팅 정보 수신 동의(marketingConsent)와는 별개의 값
	 기본값 false, 온보딩에서 알림 켜기를 선택하거나 설정 화면에서 ON으로 변경하면 true
	 */
	@Builder.Default
	private Boolean marketingPush = false;

	public void setMarketingPush(Boolean marketingPush) {
		this.marketingPush = marketingPush;
	}

	// 비밀번호 오류 횟수, 5회 오류시 LOCKED 상태됨
	// 소셜로그인 회원은 별도로 카운트하지 않으므로 nullable
	@Column(nullable = true)
	private Integer passwordCnt;

	// @Builder 어노테이션 사용중이므로 기본값이 있는 필드에 @Builder.Default 추가
	@Column(nullable = false)
	@Builder.Default
	private int cookieCnt = 0;

	@Builder.Default
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private UserStatus userStatus = UserStatus.CREATED;

	@LastModifiedDate
	private LocalDateTime updatedAt;

	private LocalDateTime lastAccessAt;

	@Builder.Default
	@Enumerated(EnumType.STRING)
	private PlantStatus plantStatus = PlantStatus.NORMAL;

//	@OneToOne(fetch = FetchType.LAZY)
//	@JoinColumn(name = "profile_plant_id")
//	private UserPlant profilePlant;
//
//	@Builder.Default
//	@Column(nullable = false)
//	private boolean isProfileAutoUpdate = true; // 프로필 식물 변경을 자동 or 수동 모드 관리

	@Builder.Default
	@Column(nullable = false)
	private boolean isCookeepsOnboarded = false; // 쿠킵스 온보딩 모달 확인 여부

	private static final com.fasterxml.jackson.databind.ObjectMapper OBJECT_MAPPER
			= new com.fasterxml.jackson.databind.ObjectMapper();

	@Column(name = "disliked_ingredients", columnDefinition = "JSON")
	private String dislikedIngredientsJson; // 못먹는 재료 목록 (JSON 배열로 저장)

	@Builder.Default
	@Column(name = "is_first_recipe_reward", nullable = false)
	private boolean isFirstRecipeReward = false;

	@Builder.Default
	@Column(name = "is_first_ingredient_reward", nullable = false)
	private boolean isFirstIngredientReward = false;

	@Builder.Default
	@Column(name = "profile_image_id", nullable = false)
	private int profileImageId = 1; // 프로필 이미지 프리셋 ID (기본값 1)

//	// 유저가 API를 통해 직접 프로필을 변경할 때 호출
//	public void updateProfilePlant(UserPlant nesUserPlant) {
//		this.profilePlant = nesUserPlant;
//		this.isProfileAutoUpdate = false; // 수동으로 변경하면 자동 갱신 모드 해제
//	}
//
//	// 새로운 식물 등록 시 시스템에 의해 호출
//	public void setProfilePlantAuto(UserPlant userPlant) {
//		if (this.isProfileAutoUpdate) {
//			this.profilePlant = userPlant;
//		}
//	}

	public void updateCookieCnt(int amount) {
		this.cookieCnt += amount;
	}

	public void updateNickname(String nickname) {
		this.nickname = nickname;
	}

	public void updatePassword(String password) {
		this.password = password;
	}

	public void updateLastAccessAt(LocalDateTime lastAccessAt) {
		this.lastAccessAt = lastAccessAt;
	}

	public void updatePlantStatus(PlantStatus plantStatus) {
		this.plantStatus = plantStatus;
	}

	public void activate() {
		this.userStatus = UserStatus.ACTIVE;
	}

	public void updatePhoneNumber(String phoneNumber) {
		this.phoneNumber = phoneNumber;
	}


	public void withdraw() {
		this.userStatus = UserStatus.WITHDRAWN;
	}


	public void updateEmail(String email) {
		this.email = email;
	}

	public void updateMarketingPush(Boolean marketingPush) {
		this.marketingPush = marketingPush;
	}

	// 설정 화면의 마케팅 정보 수신 동의 토글
	public void updateMarketingConsent(Boolean marketingConsent) {
		this.marketingConsent = marketingConsent;
	}

	public void updatePasswordCnt(Integer passwordCnt) {
		this.passwordCnt = passwordCnt;
	}

	public void updateUserStatus(UserStatus userStatus) {
		this.userStatus = userStatus;
	}

	public void confirmCookeepsOnboarding() {
		this.isCookeepsOnboarded = true;
	}

	// JSON 문자열 읽기
	public List<String> getDislikedIngredients() {
		if (dislikedIngredientsJson == null || dislikedIngredientsJson.isBlank()) {
			return Collections.emptyList();
		}
		try {
			return OBJECT_MAPPER
					.readValue(dislikedIngredientsJson, new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
		} catch (Exception e) {
			return Collections.emptyList();
		}
	}

	// 문자열로 변환해서 저장
	public void updateDislikedIngredients(List<String> ingredients) {
		try {
			this.dislikedIngredientsJson = ingredients == null || ingredients.isEmpty()
					? null
					: OBJECT_MAPPER.writeValueAsString(ingredients);
		} catch (Exception e) {
			this.dislikedIngredientsJson = null;
		}
	}

	public boolean isFirstRecipeReward() {
		return isFirstRecipeReward;
	}

	public void markFirstRecipeRewarded() {
		this.isFirstRecipeReward = true;
	}

	public boolean isFirstIngredientReward() {
		return isFirstIngredientReward;
	}

	public void markFirstIngredientRewarded() {
		this.isFirstIngredientReward = true;
	}

	// 유저선택 프로필 이미지 변경시 S3에서 가져옴
	public void updateProfileImage(int profileImageId) {
		this.profileImageId = profileImageId;
	}
}