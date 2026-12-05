#!/usr/bin/env bash
# Discord 웹훅으로 embed 하나를 보낸다.
# 사용법: send-discord.sh <제목> <색상(10진수)> <본문> [fields JSON 배열]
# 환경변수: WEBHOOK(필수), RUN_URL(제목 링크)
# - 로그나 AI 답에 @everyone이 있어도 멘션이 울리지 않게 allowed_mentions를 비운다.
set -euo pipefail

TITLE="$1"
COLOR="$2"
DESC="$3"
FIELDS="${4:-[]}"

if [[ -z "${WEBHOOK:-}" ]]; then
  echo "Discord 웹훅이 없어 알림을 건너뜁니다"
  exit 0
fi

PAYLOAD=$(jq -n \
  --arg title "$TITLE" --arg desc "$DESC" --arg url "${RUN_URL:-}" \
  --argjson color "$COLOR" --argjson fields "$FIELDS" \
  '{
    username: "CooKeep AI 진단",
    allowed_mentions: {parse: []},
    embeds: [{
      title: $title,
      url: $url,
      color: $color,
      description: (if ($desc|length) > 3800 then $desc[0:3800] + "…" else $desc end),
      fields: [$fields[] | .value = (if (.value|length) > 1000 then .value[0:1000] + "…" elif (.value|length) == 0 then "-" else .value end)]
    }]
  }')
curl -sS -f -X POST -H "Content-Type: application/json" -d "$PAYLOAD" "$WEBHOOK" > /dev/null
echo "Discord로 결과를 보냈습니다"
