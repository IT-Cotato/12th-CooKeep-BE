#!/usr/bin/env python3
"""
쿠팡 파트너스 블로그용 태그 → 장보기 수동 상품 등록 SQL 변환기

입력 파일 형식 (예시: shopping-tags.example.txt)
    # 다짐육
    <a href="https://link.coupang.com/a/..." ...><img src="..." alt="..." ...></a>
    <a href="https://link.coupang.com/a/..." ...><img src="..." alt="..." ...></a>
    # 애호박
    <a ...><img ...></a>

- '# ' 뒤에는 재료 이름(shopping_keywords.display_name)을 적는다. 탭 재료는 화면의 탭 이름이다(다짐육 O, 돼지고기다짐육 X).
- 그 아래에 받은 태그를 그대로 붙여 넣는다. 위에서부터 순서 1, 2, 3 ... 이 된다.
- 출력 SQL은 파일에 적힌 재료마다 수동(MANUAL) 상품을 모두 지우고 파일 내용대로 다시 넣는다.
  파일에 없는 재료는 건드리지 않는다.

사용법
    python3 shopping_tags_to_sql.py <입력 파일> [-o <출력 SQL 파일>]

문제가 하나라도 있으면 SQL을 만들지 않고, 어느 줄이 왜 틀렸는지 출력한 뒤 종료 코드 1로 끝난다.
외부 패키지 없이 python3 기본 라이브러리만 쓴다.
"""

import argparse
import sys
from datetime import datetime
from html.parser import HTMLParser

MAX_PRODUCTS_PER_KEYWORD = 10        # 화면에 보이는 최대 상품 수 (ShoppingPolicy와 같음)
PARTNERS_LINK_PREFIX = "https://link.coupang.com/"
MAX_LENGTH = {                       # V15 컬럼 길이
    "display_name": 50,
    "product_name": 255,
    "image_url": 500,
    "link_url": 1000,
}


class Product:
    def __init__(self, link_url, image_url, product_name, line):
        self.link_url = link_url
        self.image_url = image_url
        self.product_name = product_name
        self.line = line


class Section:
    def __init__(self, name, line):
        self.name = name
        self.line = line
        self.html_lines = []         # (줄 번호, 내용)
        self.products = []


class BlogTagParser(HTMLParser):
    """<a href><img src alt></a> 묶음 하나를 상품 하나로 읽는다. 속성 값의 &amp; 같은 엔티티는 자동으로 풀린다."""

    def __init__(self, section, errors):
        super().__init__(convert_charrefs=True)
        self.section = section
        self.errors = errors
        self.line_offset = 0
        self.current_a = None        # {"href", "img", "line"}

    def where(self):
        return f"{self.line_offset + self.getpos()[0]}번째 줄"

    def error(self, message):
        self.errors.append(f"[{self.section.name}] {self.where()}: {message}")

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "a":
            if self.current_a is not None:
                self.errors.append(f"[{self.section.name}] {self.current_a['line']}: <a> 태그가 닫히지 않은 채 "
                                   f"{self.where()}에서 새 <a> 태그가 시작됨 (태그가 잘렸는지 확인)")
            self.current_a = {"href": (attrs.get("href") or "").strip(), "img": None, "line": self.where()}
        elif tag == "img":
            if self.current_a is None:
                self.error("<a> 밖에 <img>가 있음 (태그가 잘렸는지 확인)")
                return
            if self.current_a["img"] is not None:
                self.error("<a> 하나에 <img>가 두 개 이상 있음")
                return
            self.current_a["img"] = {
                "src": (attrs.get("src") or "").strip(),
                "alt": (attrs.get("alt") or "").strip(),
            }
        else:
            self.error(f"블로그용 태그에 없는 <{tag}> 태그가 있음 (일반 태그·iframe이 아닌 블로그용 태그를 붙여 넣었는지 확인)")

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)

    def handle_endtag(self, tag):
        if tag != "a":
            return
        if self.current_a is None:
            self.error("짝이 없는 </a>")
            return
        a, self.current_a = self.current_a, None
        if a["img"] is None:
            self.errors.append(f"[{self.section.name}] {a['line']}: <a> 안에 <img>가 없음")
            return
        self.section.products.append(Product(a["href"], a["img"]["src"], a["img"]["alt"], a["line"]))

    def handle_data(self, data):
        if data.strip():
            self.error(f"태그 밖에 글자가 있음: {data.strip()[:30]!r}")

    def finish(self):
        self.close()
        if self.current_a is not None:
            self.errors.append(f"[{self.section.name}] {self.current_a['line']}: <a> 태그가 닫히지 않음 (</a> 누락)")


def read_sections(path, errors):
    sections = []
    current = None
    with open(path, encoding="utf-8-sig") as f:
        for line_no, raw in enumerate(f, start=1):
            line = raw.rstrip("\n")
            stripped = line.strip()
            if not stripped:
                continue
            if stripped.startswith("#"):
                name = stripped.lstrip("#").strip()
                if not name:
                    errors.append(f"{line_no}번째 줄: '#' 뒤에 재료 이름이 없음")
                    current = None
                    continue
                current = Section(name, line_no)
                sections.append(current)
            elif current is None:
                errors.append(f"{line_no}번째 줄: 재료 이름(# 재료) 줄보다 태그가 먼저 나옴")
            else:
                current.html_lines.append((line_no, line))
    return sections


def parse_section(section, errors):
    if not section.html_lines:
        errors.append(f"[{section.name}] {section.line}번째 줄: 태그가 하나도 없음 (상품을 모두 내리려면 템플릿 [2]를 쓴다)")
        return
    # 줄마다 파서에 넣어 에러 위치를 원본 파일 줄 번호로 알려 준다. 태그가 여러 줄에 걸쳐 있어도 된다.
    parser = BlogTagParser(section, errors)
    first_line = section.html_lines[0][0]
    parser.line_offset = first_line - 1
    expected = first_line
    text = []
    for line_no, line in section.html_lines:
        text.append("\n" * (line_no - expected) + line + "\n")   # 빈 줄을 되살려 줄 번호를 맞춘다
        expected = line_no + 1
    parser.feed("".join(text))
    parser.finish()


def validate(sections, errors):
    seen_names = {}
    for section in sections:
        if section.name in seen_names:
            errors.append(f"[{section.name}] {section.line}번째 줄: 같은 재료가 {seen_names[section.name]}번째 줄에도 있음 (한 곳으로 합친다)")
        else:
            seen_names[section.name] = section.line
        if len(section.name) > MAX_LENGTH["display_name"]:
            errors.append(f"[{section.name}] {section.line}번째 줄: 재료 이름이 너무 김")

        if section.html_lines and not section.products:
            # 주석만 있는 등 태그 줄은 있는데 상품을 하나도 읽지 못한 경우 (빈 INSERT가 만들어지는 것을 막는다)
            errors.append(f"[{section.name}] {section.line}번째 줄: 읽은 상품이 하나도 없음 (블로그용 태그가 맞는지 확인)")
        if len(section.products) > MAX_PRODUCTS_PER_KEYWORD:
            errors.append(f"[{section.name}] 상품이 {len(section.products)}개 (최대 {MAX_PRODUCTS_PER_KEYWORD}개)")

        seen_links = {}
        for p in section.products:
            if not p.link_url.startswith(PARTNERS_LINK_PREFIX):
                errors.append(f"[{section.name}] {p.line}: href가 파트너스 링크({PARTNERS_LINK_PREFIX}...)가 아님: {p.link_url[:60]!r}")
            if not p.image_url.startswith("https://"):
                errors.append(f"[{section.name}] {p.line}: img src가 https:// 주소가 아님: {p.image_url[:60]!r}")
            if not p.product_name:
                errors.append(f"[{section.name}] {p.line}: img alt(상품명)가 비어 있음")
            for field in ("product_name", "image_url", "link_url"):
                value = getattr(p, field)
                if len(value) > MAX_LENGTH[field]:
                    errors.append(f"[{section.name}] {p.line}: {field} 길이 {len(value)}자 (최대 {MAX_LENGTH[field]}자)")
            if p.link_url in seen_links:
                errors.append(f"[{section.name}] {p.line}: 같은 상품 링크가 {seen_links[p.link_url]}에도 있음")
            else:
                seen_links[p.link_url] = p.line


def sql_string(value):
    # MySQL 기본 모드에서는 백슬래시도 이스케이프 문자라 함께 바꾼다
    return "'" + value.replace("\\", "\\\\").replace("'", "''") + "'"


def keyword_id_subquery(name):
    # 재료 이름이 틀렸거나 그 재료에 API 상품이 있으면 NULL → shopping_keyword_id NOT NULL 위반으로 실행이 멈춘다.
    # (JOIN으로 쓰면 이름이 틀려도 에러 없이 0행이 들어가므로 일부러 스칼라 서브쿼리를 쓴다.)
    return (
        "(SELECT k.shopping_keyword_id FROM shopping_keywords k\n"
        f"        WHERE k.display_name = {sql_string(name)}\n"
        "          AND NOT EXISTS (SELECT 1 FROM shopping_products a\n"
        "                          WHERE a.shopping_keyword_id = k.shopping_keyword_id AND a.source = 'API'))"
    )


def build_sql(sections, input_name):
    total = sum(len(s.products) for s in sections)
    out = []
    out.append(f"-- 장보기 수동 상품 등록 SQL (shopping_tags_to_sql.py로 생성, 직접 고치지 않는다)")
    out.append(f"-- 입력: {input_name}")
    out.append(f"-- 생성: {datetime.now().strftime('%Y-%m-%d %H:%M:%S')}")
    out.append(f"-- 재료 {len(sections)}개, 상품 {total}개")
    out.append("--")
    out.append("-- 파일에 있는 재료마다 수동(MANUAL) 상품을 모두 지우고 다시 넣는다. 파일에 없는 재료는 건드리지 않는다.")
    out.append("-- 전체가 트랜잭션 하나다. 배치 실행(mysql ... < 파일, --force 없이)은 에러가 나면 그 자리에서 멈추고 롤백된다.")
    out.append("-- 대화형 SOURCE나 붙여 넣기로 실행하지 않는다. 에러 뒤에도 다음 문장과 COMMIT이 실행된다.")
    out.append("--   ERROR 1048 'shopping_keyword_id' cannot be null → 재료 이름이 틀렸거나 그 재료에 API 상품이 있음")
    out.append("--   ERROR 1062 Duplicate entry → 같은 재료 블록이 두 번 실행됨 (생성기를 거치지 않고 고친 경우)")
    out.append("")
    out.append("-- Workbench safe update 모드에서 DELETE가 막히지 않게 잠시 끄고, 끝에서 원래 값으로 되돌린다")
    out.append("-- (에러로 멈췄다면 ROLLBACK 뒤에 맨 아래 SET SQL_SAFE_UPDATES 줄을 직접 실행한다)")
    out.append("SET @OLD_SQL_SAFE_UPDATES = @@SQL_SAFE_UPDATES;")
    out.append("SET SQL_SAFE_UPDATES = 0;")
    out.append("")
    out.append("START TRANSACTION;")
    for s in sections:
        out.append("")
        out.append(f"-- {s.name} ({len(s.products)}개)")
        out.append("DELETE p")
        out.append("FROM shopping_products p")
        out.append("JOIN shopping_keywords k ON k.shopping_keyword_id = p.shopping_keyword_id")
        out.append(f"WHERE k.display_name = {sql_string(s.name)}")
        out.append("  AND p.source = 'MANUAL';")
        out.append("")
        out.append("INSERT INTO shopping_products")
        out.append("    (shopping_keyword_id, source, product_name, image_url, link_url, display_order, created_at)")
        out.append(f"SELECT {keyword_id_subquery(s.name)},")
        out.append("       'MANUAL', v.product_name, v.image_url, v.link_url, v.display_order, NOW(6)")
        out.append("FROM (")
        for i, p in enumerate(s.products, start=1):
            values = f"{sql_string(p.product_name)}, {sql_string(p.image_url)}, {sql_string(p.link_url)}"
            if i == 1:
                out.append(f"              SELECT {i} AS display_order, {sql_string(p.product_name)} AS product_name, "
                           f"{sql_string(p.image_url)} AS image_url, {sql_string(p.link_url)} AS link_url")
            else:
                out.append(f"    UNION ALL SELECT {i}, {values}")
        out.append(") v;")

    out.append("")
    out.append("-- 확인: 파일과 DB의 상품 수가 다른 재료 (0행이어야 한다)")
    out.append("SELECT e.display_name, e.expected, COUNT(p.shopping_product_id) AS actual")
    out.append("FROM (")
    for i, s in enumerate(sections):
        prefix = "              SELECT" if i == 0 else "    UNION ALL SELECT"
        alias = " AS display_name" if i == 0 else ""
        alias2 = " AS expected" if i == 0 else ""
        out.append(f"{prefix} {sql_string(s.name)}{alias}, {len(s.products)}{alias2}")
    out.append(") e")
    out.append("JOIN shopping_keywords k ON k.display_name = e.display_name")
    out.append("LEFT JOIN shopping_products p ON p.shopping_keyword_id = k.shopping_keyword_id AND p.source = 'MANUAL'")
    out.append("GROUP BY e.display_name, e.expected")
    out.append("HAVING COUNT(p.shopping_product_id) <> e.expected;")
    out.append("")
    out.append("COMMIT;")
    out.append("")
    out.append("SET SQL_SAFE_UPDATES = @OLD_SQL_SAFE_UPDATES;")
    out.append("")
    return "\n".join(out)


def main():
    arg_parser = argparse.ArgumentParser(description="쿠팡 파트너스 블로그용 태그 → 장보기 수동 상품 등록 SQL")
    arg_parser.add_argument("input", help="태그를 붙여 넣은 입력 파일 (UTF-8)")
    arg_parser.add_argument("-o", "--output", help="출력 SQL 파일 (없으면 화면에 출력)")
    args = arg_parser.parse_args()

    errors = []
    sections = read_sections(args.input, errors)
    for section in sections:
        parse_section(section, errors)
    validate(sections, errors)
    if not sections and not errors:
        errors.append("재료가 하나도 없음 ('# 재료 이름' 줄로 시작한다)")

    if errors:
        print(f"SQL을 만들지 않았습니다. 문제 {len(errors)}건:", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        sys.exit(1)

    sql = build_sql(sections, args.input.rsplit("/", 1)[-1])
    if args.output:
        with open(args.output, "w", encoding="utf-8") as f:
            f.write(sql)
    else:
        sys.stdout.write(sql)

    total = sum(len(s.products) for s in sections)
    print(f"재료 {len(sections)}개, 상품 {total}개", file=sys.stderr)
    for s in sections:
        mark = "" if len(s.products) >= 5 else "  (5개 미만)"
        print(f"  {s.name}: {len(s.products)}개{mark}", file=sys.stderr)


if __name__ == "__main__":
    main()
