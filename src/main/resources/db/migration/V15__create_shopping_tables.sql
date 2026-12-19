-- src/main/resources/db/migration/V15__create_shopping_tables.sql

-- 장보기(쿠팡 파트너스) 테이블
-- shopping_keywords            : 쿠팡 검색 대상 재료 (카테고리 탭 40 + 이번 주 재료 후보 전용 37 + 예비 3 = 80행, 고정 기준 데이터)
-- shopping_products            : 재료별 상품 (수동 배너 / API 상품 공용, 운영 데이터라 별도 SQL로 등록)
-- weekly_featured_ingredients  : 주차별 이번 주 재료
-- shopping_banners             : 1인분 장보기 배너 링크 (배너 UI는 프론트가 그림, 운영 데이터라 별도 SQL로 등록)

CREATE TABLE IF NOT EXISTS `shopping_keywords` (
    `shopping_keyword_id`    BIGINT NOT NULL AUTO_INCREMENT,
    `created_at`             DATETIME(6) DEFAULT NULL,
    -- 기본 재료 연결. DB에 없는 재료(ex. 그릭요거트)는 NULL
    `default_ingredient_id`  BIGINT DEFAULT NULL,
    -- 탭 이름이자 "이번 주는 {이름}을 활용해 볼까요?" 표시명
    `display_name`           VARCHAR(50) NOT NULL,
    -- 쿠팡 검색어 (API 단계에서 사용)
    `search_keyword`         VARCHAR(100) NOT NULL,
    -- 장보기 카테고리 (VEGETABLE / MEAT / DAIRY_EGG / READY_MEAL). NULL이면 탭이 아님
    -- default_ingredients.category와 값은 별개 (콩나물·두부·즉석밥 등 8개가 다름), 타입은 같은 Category enum이라 ENUM 정의를 맞춤
    `category`               ENUM('BAKERY','BEAN','BEVERAGE','DAIRY_EGG','ETC','FERMENTED','FRUIT','GRAIN_RICE_NOODLE','MEAT','READY_MEAL','SEAFOOD','SEASONING_SAUCE','SNACK_DESSERT','VEGETABLE') DEFAULT NULL,
    -- 카테고리 안 탭 순서(1~10). 예비·후보 전용 행은 NULL
    `display_order`          INT DEFAULT NULL,
    -- 예비 키워드: 이번 주 재료와 겹치는 탭을 그 주에만 대신함
    `is_reserve`             BIT(1) NOT NULL DEFAULT b'0',
    -- 이번 주 재료 후보(62개) 여부
    `weekly_candidate`       BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (`shopping_keyword_id`),
    UNIQUE KEY `uk_shopping_keywords_default_ingredient_id` (`default_ingredient_id`),
    UNIQUE KEY `uk_shopping_keywords_category_display_order` (`category`, `display_order`),
    CONSTRAINT `FK_shopping_keywords_default_ingredient_id` FOREIGN KEY (`default_ingredient_id`) REFERENCES `default_ingredients` (`default_ingredient_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `shopping_products` (
    `shopping_product_id`    BIGINT NOT NULL AUTO_INCREMENT,
    `created_at`             DATETIME(6) DEFAULT NULL,
    `shopping_keyword_id`    BIGINT NOT NULL,
    -- MANUAL(블로그용 태그 배너) / API(쿠팡 Open API)
    `source`                 ENUM('API','MANUAL') NOT NULL,
    -- 수동: alt / API: productName
    `product_name`           VARCHAR(255) NOT NULL,
    -- 수동: img src / API: productImage
    `image_url`              VARCHAR(500) NOT NULL,
    -- 수동: href / API: productUrl (traceid·subId 포함)
    `link_url`               VARCHAR(1000) NOT NULL,
    -- 수동: 등록 순서 / API: rank
    `display_order`          INT NOT NULL,
    -- API 전용 (수동은 NULL)
    `coupang_product_id`     BIGINT DEFAULT NULL,
    `price`                  INT DEFAULT NULL,
    PRIMARY KEY (`shopping_product_id`),
    -- 순서 중복 방지 + 키워드별 상품 조회 인덱스
    UNIQUE KEY `uk_shopping_products_keyword_source_order` (`shopping_keyword_id`, `source`, `display_order`),
    CONSTRAINT `FK_shopping_products_shopping_keyword_id` FOREIGN KEY (`shopping_keyword_id`) REFERENCES `shopping_keywords` (`shopping_keyword_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `weekly_featured_ingredients` (
    `weekly_featured_ingredient_id`  BIGINT NOT NULL AUTO_INCREMENT,
    `created_at`                     DATETIME(6) DEFAULT NULL,
    -- 그 주 월요일. UNIQUE로 한 주에 재료 하나를 보장
    `week_start_date`                DATE NOT NULL,
    `shopping_keyword_id`            BIGINT NOT NULL,
    PRIMARY KEY (`weekly_featured_ingredient_id`),
    UNIQUE KEY `uk_weekly_featured_ingredients_week_start_date` (`week_start_date`),
    CONSTRAINT `FK_weekly_featured_ingredients_shopping_keyword_id` FOREIGN KEY (`shopping_keyword_id`) REFERENCES `shopping_keywords` (`shopping_keyword_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `shopping_banners` (
    `shopping_banner_id`  BIGINT NOT NULL AUTO_INCREMENT,
    `created_at`          DATETIME(6) DEFAULT NULL,
    -- 쿠팡 파트너스 간편 링크. 가장 최근 행 1개를 쓰고, 교체할 때는 새 행을 INSERT한다
    `link_url`            VARCHAR(1000) NOT NULL,
    PRIMARY KEY (`shopping_banner_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- shopping_keywords 시드 (80행)
-- id를 하드코딩하지 않고 default_ingredient 이름으로 연결한다(환경마다 id가 달라도 안전).
-- LEFT JOIN: 이름이 없는 재료는 연결만 NULL이 되고 행은 들어간다(현재 의도된 NULL은 그릭요거트 1개).
-- 열 순서: 기본 재료명, 표시명, 쿠팡 검색어, 장보기 카테고리, 탭 순서, 예비 여부, 이번 주 후보 여부
INSERT INTO `shopping_keywords`
    (`default_ingredient_id`, `display_name`, `search_keyword`, `category`, `display_order`, `is_reserve`, `weekly_candidate`, `created_at`)
SELECT di.`default_ingredient_id`, s.display_name, s.search_keyword, s.category, s.display_order, s.is_reserve, s.weekly_candidate, NOW(6)
FROM (
    -- 탭: 채소
              SELECT '콩나물' AS ingredient_name, '콩나물' AS display_name, '콩나물' AS search_keyword, 'VEGETABLE' AS category, 1 AS display_order, 0 AS is_reserve, 1 AS weekly_candidate
    UNION ALL SELECT '당근',           '당근',        '당근',               'VEGETABLE',  2,    0, 1
    UNION ALL SELECT '양배추',         '양배추',      '양배추',             'VEGETABLE',  3,    0, 1
    UNION ALL SELECT '감자',           '감자',        '감자',               'VEGETABLE',  4,    0, 1
    UNION ALL SELECT '토마토',         '토마토',      '토마토',             'VEGETABLE',  5,    0, 1
    UNION ALL SELECT '무',             '무',          '무',                 'VEGETABLE',  6,    0, 1
    UNION ALL SELECT '파프리카',       '파프리카',    '파프리카',           'VEGETABLE',  7,    0, 1
    UNION ALL SELECT '오이',           '오이',        '오이',               'VEGETABLE',  8,    0, 1
    UNION ALL SELECT '마늘',           '마늘',        '마늘',               'VEGETABLE',  9,    0, 0
    UNION ALL SELECT '숙주',           '숙주',        '숙주',               'VEGETABLE', 10,    0, 1
    -- 탭: 육류
    UNION ALL SELECT '삼겹살',         '삼겹살',      '삼겹살 소포장',      'MEAT',       1,    0, 1
    UNION ALL SELECT '목살',           '목살',        '돼지 목살 구이용',   'MEAT',       2,    0, 1
    UNION ALL SELECT '앞다리살',       '앞다리살',    '돼지 앞다리살',      'MEAT',       3,    0, 1
    UNION ALL SELECT '돼지고기다짐육', '다짐육',      '돼지고기 다짐육',    'MEAT',       4,    0, 1
    UNION ALL SELECT '불고기용소고기', '불고기용',    '소고기 불고기용',    'MEAT',       5,    0, 1
    UNION ALL SELECT '국거리소고기',   '국거리',      '소고기 국거리',      'MEAT',       6,    0, 1
    UNION ALL SELECT '차돌박이',       '차돌박이',    '차돌박이',           'MEAT',       7,    0, 1
    UNION ALL SELECT '닭가슴살',       '닭가슴살',    '닭가슴살',           'MEAT',       8,    0, 1
    UNION ALL SELECT '닭다리',         '닭다리',      '순살 닭다리살',      'MEAT',       9,    0, 1
    UNION ALL SELECT '훈제오리',       '훈제오리',    '훈제오리 슬라이스',  'MEAT',      10,    0, 1
    -- 탭: 유제품·계란
    UNION ALL SELECT '계란',           '계란',        '계란 10구',          'DAIRY_EGG',  1,    0, 1
    UNION ALL SELECT '우유',           '우유',        '우유 900ml',         'DAIRY_EGG',  2,    0, 1
    UNION ALL SELECT '슬라이스치즈',   '슬라이스치즈', '슬라이스 치즈',     'DAIRY_EGG',  3,    0, 1
    UNION ALL SELECT '모짜렐라치즈',   '모짜렐라',    '모짜렐라 치즈',      'DAIRY_EGG',  4,    0, 1
    UNION ALL SELECT '플레인요거트',   '요거트',      '플레인 요거트',      'DAIRY_EGG',  5,    0, 0
    UNION ALL SELECT '버터',           '버터',        '버터 소용량',        'DAIRY_EGG',  6,    0, 0
    UNION ALL SELECT '생크림',         '생크림',      '생크림',             'DAIRY_EGG',  7,    0, 1
    UNION ALL SELECT '두부',           '두부',        '두부',               'DAIRY_EGG',  8,    0, 1
    UNION ALL SELECT '두유',           '두유',        '두유',               'DAIRY_EGG',  9,    0, 0
    UNION ALL SELECT '체다치즈',       '체다치즈',    '체다 치즈 슬라이스', 'DAIRY_EGG', 10,    0, 0
    -- 탭: 즉석·간편식 (이번 주 후보에서 제외된 카테고리)
    UNION ALL SELECT '즉석밥',         '즉석밥',      '즉석밥',             'READY_MEAL', 1,    0, 0
    UNION ALL SELECT '냉동볶음밥',     '볶음밥',      '냉동 볶음밥',        'READY_MEAL', 2,    0, 0
    UNION ALL SELECT '만두',           '만두',        '냉동 만두',          'READY_MEAL', 3,    0, 0
    UNION ALL SELECT '라면',           '라면',        '라면',               'READY_MEAL', 4,    0, 0
    UNION ALL SELECT '냉동우동',       '우동',        '냉동 우동',          'READY_MEAL', 5,    0, 0
    UNION ALL SELECT '즉석국',         '즉석국',      '즉석 국',            'READY_MEAL', 6,    0, 0
    UNION ALL SELECT '즉석찌개',       '즉석찌개',    '즉석 찌개',          'READY_MEAL', 7,    0, 0
    UNION ALL SELECT '즉석카레',       '카레',        '3분 카레',           'READY_MEAL', 8,    0, 0
    UNION ALL SELECT '떡갈비',         '떡갈비',      '떡갈비',             'READY_MEAL', 9,    0, 0
    UNION ALL SELECT '치킨너겟',       '치킨너겟',    '치킨너겟',           'READY_MEAL',10,    0, 0
    -- 예비 키워드 (카테고리당 1개, 탭 순서 없음)
    UNION ALL SELECT '옥수수',         '옥수수',      '옥수수',             'VEGETABLE',  NULL, 1, 0
    UNION ALL SELECT '항정살',         '항정살',      '항정살',             'MEAT',       NULL, 1, 0
    UNION ALL SELECT '그릭요거트',     '그릭요거트',  '그릭요거트',         'DAIRY_EGG',  NULL, 1, 0
    -- 이번 주 재료 후보 전용 (탭 아님)
    UNION ALL SELECT '애호박',         '애호박',      '애호박',             NULL, NULL, 0, 1
    UNION ALL SELECT '상추',           '상추',        '상추',               NULL, NULL, 0, 1
    UNION ALL SELECT '방울토마토',     '방울토마토',  '방울토마토',         NULL, NULL, 0, 1
    UNION ALL SELECT '대파',           '대파',        '대파',               NULL, NULL, 0, 1
    UNION ALL SELECT '새송이버섯',     '새송이버섯',  '새송이버섯',         NULL, NULL, 0, 1
    UNION ALL SELECT '깻잎',           '깻잎',        '깻잎',               NULL, NULL, 0, 1
    UNION ALL SELECT '부추',           '부추',        '부추',               NULL, NULL, 0, 1
    UNION ALL SELECT '브로콜리',       '브로콜리',    '브로콜리',           NULL, NULL, 0, 1
    UNION ALL SELECT '시금치',         '시금치',      '시금치',             NULL, NULL, 0, 1
    UNION ALL SELECT '느타리버섯',     '느타리버섯',  '느타리버섯',         NULL, NULL, 0, 1
    UNION ALL SELECT '양파',           '양파',        '양파',               NULL, NULL, 0, 1
    UNION ALL SELECT '가지',           '가지',        '가지',               NULL, NULL, 0, 1
    UNION ALL SELECT '단호박',         '단호박',      '단호박',             NULL, NULL, 0, 1
    UNION ALL SELECT '고구마',         '고구마',      '고구마',             NULL, NULL, 0, 1
    UNION ALL SELECT '청경채',         '청경채',      '청경채',             NULL, NULL, 0, 1
    UNION ALL SELECT '팽이버섯',       '팽이버섯',    '팽이버섯',           NULL, NULL, 0, 1
    UNION ALL SELECT '닭안심',         '닭안심',      '닭안심',             NULL, NULL, 0, 1
    UNION ALL SELECT '고등어',         '고등어',      '고등어',             NULL, NULL, 0, 1
    UNION ALL SELECT '연어',           '연어',        '연어',               NULL, NULL, 0, 1
    UNION ALL SELECT '새우',           '새우',        '새우',               NULL, NULL, 0, 1
    UNION ALL SELECT '칵테일새우',     '칵테일새우',  '칵테일새우',         NULL, NULL, 0, 1
    UNION ALL SELECT '오징어',         '오징어',      '오징어',             NULL, NULL, 0, 1
    UNION ALL SELECT '바지락',         '바지락',      '바지락',             NULL, NULL, 0, 1
    UNION ALL SELECT '어묵',           '어묵',        '어묵',               NULL, NULL, 0, 1
    UNION ALL SELECT '두부면',         '두부면',      '두부면',             NULL, NULL, 0, 1
    UNION ALL SELECT '떡',             '떡',          '떡',                 NULL, NULL, 0, 1
    UNION ALL SELECT '떡국떡',         '떡국떡',      '떡국떡',             NULL, NULL, 0, 1
    UNION ALL SELECT '소면',           '소면',        '소면',               NULL, NULL, 0, 1
    UNION ALL SELECT '파스타면',       '파스타면',    '파스타면',           NULL, NULL, 0, 1
    UNION ALL SELECT '당면',           '당면',        '당면',               NULL, NULL, 0, 1
    UNION ALL SELECT '식빵',           '식빵',        '식빵',               NULL, NULL, 0, 1
    UNION ALL SELECT '또띠아',         '또띠아',      '또띠아',             NULL, NULL, 0, 1
    UNION ALL SELECT '김치',           '김치',        '김치',               NULL, NULL, 0, 1
    UNION ALL SELECT '사과',           '사과',        '사과',               NULL, NULL, 0, 1
    UNION ALL SELECT '바나나',         '바나나',      '바나나',             NULL, NULL, 0, 1
    UNION ALL SELECT '아보카도',       '아보카도',    '아보카도',           NULL, NULL, 0, 1
    UNION ALL SELECT '레몬',           '레몬',        '레몬',               NULL, NULL, 0, 1
) s
LEFT JOIN `default_ingredients` di ON di.`default_ingredient` = s.ingredient_name;
