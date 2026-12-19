-- docs/shopping/shopping-manual-data.sql
--
-- 장보기 수동 단계 데이터 등록 템플릿 (상품 배너, 1인분 장보기 링크)
-- Flyway 마이그레이션이 아니다. 필요한 블록만 복사해 값을 채우고 DB 클라이언트에서 직접 실행한다.
-- 절차와 주의 사항은 같은 폴더의 shopping-manual-data-guide.md를 본다.
--
-- 블록 목록
--   [0] 등록 전 확인: 재료 이름 · API 상품 존재 여부
--   [1] 재료 하나의 수동 상품 교체 (지우고 다시 넣기)
--   [2] 재료 하나의 수동 상품 전부 삭제
--   [3] 1인분 장보기 배너 링크 등록
--   [4] 등록 후 확인


-- =====================================================================
-- [0] 등록 전 확인
-- =====================================================================

-- 0-1. 재료 이름(display_name) 목록. 상품을 넣을 때는 여기 나오는 이름을 그대로 쓴다.
--      탭은 화면의 탭 이름(예: 다짐육), 후보 전용은 DB 재료명(예: 애호박)이다.
SELECT k.shopping_keyword_id,
       k.display_name,
       k.category,
       k.display_order,
       k.is_reserve + 0       AS is_reserve,        -- BIT(1)이라 숫자로 바꿔 보여 준다
       k.weekly_candidate + 0 AS weekly_candidate
FROM shopping_keywords k
ORDER BY k.category IS NULL, k.category, k.is_reserve, k.display_order, k.display_name;

-- 0-2. 등록할 재료에 API 상품이 이미 있는지 확인한다. 0이 아니면 수동 상품을 넣지 않는다.
SELECT COUNT(*) AS api_product_count
FROM shopping_products p
JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id
WHERE k.display_name = '{재료 이름}'
  AND p.source = 'API';


-- =====================================================================
-- [1] 재료 하나의 수동 상품 교체 (손으로 쓸 때)
--     - 상품 등록은 보통 shopping_tags_to_sql.py로 SQL을 만든다. 이 블록은 그 출력과 같은 모양이며,
--       태그 한두 개를 급히 고칠 때처럼 스크립트 없이 쓸 때만 쓴다.
--     - 그 재료의 MANUAL 상품을 모두 지우고, 아래 목록을 1번부터 다시 넣는다.
--     - {재료 이름}은 DELETE와 INSERT 두 곳 모두 같은 값으로 바꾼다.
--     - 블로그용 태그에서 값만 옮긴다:
--         <a href="(link_url)" ...><img src="(image_url)" alt="(product_name)" ...></a>
--     - 값에 작은따옴표(')가 있으면 두 개('')로, 백슬래시(\)는 두 개(\\)로 적는다. &amp;는 &로 적는다.
--     - 상품은 최대 10개까지 화면에 나온다(순서 1~10).
--     - 재료 이름이 틀렸거나 그 재료에 API 상품이 있으면 INSERT가
--       ERROR 1048 'shopping_keyword_id' cannot be null 로 실패한다. 이때는 ROLLBACK 한다(DELETE도 취소된다).
-- =====================================================================
-- Workbench safe update 모드에서 DELETE가 막히지 않게 잠시 끈다 (끝에서 원래 값으로 되돌린다)
SET @OLD_SQL_SAFE_UPDATES = @@SQL_SAFE_UPDATES;
SET SQL_SAFE_UPDATES = 0;

START TRANSACTION;

DELETE p
FROM shopping_products p
JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id
WHERE k.display_name = '{재료 이름}'
  AND p.source = 'MANUAL';

INSERT INTO shopping_products
    (shopping_keyword_id, source, product_name, image_url, link_url, display_order, created_at)
SELECT (SELECT k.shopping_keyword_id FROM shopping_keywords k
        WHERE k.display_name = '{재료 이름}'
          AND NOT EXISTS (SELECT 1 FROM shopping_products a
                          WHERE a.shopping_keyword_id = k.shopping_keyword_id AND a.source = 'API')),
       'MANUAL', v.product_name, v.image_url, v.link_url, v.display_order, NOW(6)
FROM (
    --        순서                 alt                          img src                         href
              SELECT 1 AS display_order, '{alt}' AS product_name, '{img src}' AS image_url, '{href}' AS link_url
    UNION ALL SELECT 2,                  '{alt}',                 '{img src}',              '{href}'
    UNION ALL SELECT 3,                  '{alt}',                 '{img src}',              '{href}'
) v;

-- 에러 없이 끝났으면 COMMIT, 에러가 났으면 ROLLBACK 한 뒤 아래 SET 줄로 safe update 설정을 되돌린다.
COMMIT;
SET SQL_SAFE_UPDATES = @OLD_SQL_SAFE_UPDATES;


-- =====================================================================
-- [2] 재료 하나의 수동 상품 전부 삭제
-- =====================================================================
SET @OLD_SQL_SAFE_UPDATES = @@SQL_SAFE_UPDATES;
SET SQL_SAFE_UPDATES = 0;

DELETE p
FROM shopping_products p
JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id
WHERE k.display_name = '{재료 이름}'
  AND p.source = 'MANUAL';

SET SQL_SAFE_UPDATES = @OLD_SQL_SAFE_UPDATES;


-- =====================================================================
-- [3] 1인분 장보기 배너 링크 등록
--     - 파트너스 '간편 링크 만들기'로 만든 URL(https://link.coupang.com/a/...)을 넣는다.
--       일반 쿠팡 검색 URL(coupang.com/np/search?q=...)은 수익이 잡히지 않는다.
--     - 링크를 바꿀 때도 UPDATE하지 않고 새 행을 넣는다. 가장 최근 행이 쓰이고 이전 행은 이력으로 남는다.
--     - created_at = NOW(6)을 빼면 안 된다. NULL이면 최근 행으로 잡히지 않아 새 링크가 무시된다.
-- =====================================================================
INSERT INTO shopping_banners (link_url, created_at)
VALUES ('{간편 링크 URL}', NOW(6));


-- =====================================================================
-- [4] 등록 후 확인
-- =====================================================================

-- 4-1. 방금 등록한 재료의 상품. 화면에 나오는 순서와 같다.
SELECT p.display_order, p.source, p.product_name, p.image_url, p.link_url, p.created_at
FROM shopping_products p
JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id
WHERE k.display_name = '{재료 이름}'
ORDER BY p.display_order;

-- 4-2. 재료별 상품 수 (80개 전체). 상품 수에 따라 이번 주 재료 선정 순위가 정해진다.
--      이번 주 재료 후보(weekly_candidate = 1)는 10개 이상이어야 1순위 후보가 된다.
SELECT k.display_name,
       k.category,
       k.display_order,
       k.is_reserve + 0       AS is_reserve,
       k.weekly_candidate + 0 AS weekly_candidate,
       SUM(p.source = 'MANUAL') AS manual_count,
       SUM(p.source = 'API')    AS api_count
FROM shopping_keywords k
LEFT JOIN shopping_products p ON p.shopping_keyword_id = k.shopping_keyword_id
GROUP BY k.shopping_keyword_id, k.display_name, k.category, k.display_order, k.is_reserve, k.weekly_candidate
ORDER BY k.category IS NULL, k.category, k.is_reserve, k.display_order, k.display_name;

-- 4-3. 한 재료에 MANUAL과 API가 섞인 경우 (0행이어야 한다)
SELECT k.display_name
FROM shopping_products p
JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id
GROUP BY k.shopping_keyword_id, k.display_name
HAVING COUNT(DISTINCT p.source) > 1;

-- 4-4. 지금 쓰이는 배너 링크 (API와 같은 정렬: created_at, id 내림차순)
SELECT shopping_banner_id, link_url, created_at
FROM shopping_banners
ORDER BY created_at DESC, shopping_banner_id DESC
LIMIT 1;
