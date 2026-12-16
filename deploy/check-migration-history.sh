#!/usr/bin/env bash
set -euo pipefail

base="$1"
paths=(src/main/resources/db/migration src/main/java/db/migration)
# 이미 main에 존재하는 SQL과 Java 파일의 바이트를 보호한다. 이름 변경도 삭제로 검사한다.
changed=$(git diff --no-renames --name-only --diff-filter=CDMRTUXB "$base" HEAD -- "${paths[@]}")
if [[ -n "$changed" ]]; then
  printf '기존 마이그레이션 변경 감지\n%s\n' "$changed" >&2
  exit 1
fi

versions() {
  git ls-tree -r --name-only "$1" -- "${paths[@]}" |
    sed -nE 's@.*/V([0-9]{14})__[^/]+\.(sql|java)$@\1@p' | LC_ALL=C sort -u
}

latest_base=$(versions "$base" | tail -1)
if [[ -n "$latest_base" ]]; then
  added=$(git diff --no-renames --name-only --diff-filter=A "$base" HEAD -- "${paths[@]}")
  while IFS= read -r file; do
    if [[ "${file##*/}" =~ ^V([0-9]{14})__ ]] && [[ "${BASH_REMATCH[1]}" < "$latest_base" || "${BASH_REMATCH[1]}" == "$latest_base" ]]; then
      echo "신규 마이그레이션 버전은 기존 main의 최신 버전보다 높아야 합니다: $file" >&2
      exit 1
    fi
  done <<< "$added"
fi

latest_candidate=$(versions HEAD | tail -1)
if [[ -n "$latest_base" && "$latest_base" != "$latest_candidate" ]]; then
  printf '%s\n' "$latest_base"
else
  # 마이그레이션 추가가 없는 릴리스도 기존 스키마에서 최신 버전까지 업그레이드를 검사한다.
  versions HEAD | tail -2 | sed -n '1p'
fi
