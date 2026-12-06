#!/usr/bin/env bash
# 개발 AI 러너(결정 49, 50) — 15초마다 서버에 일을 묻는다.
#   PLAN: 게임 저장소를 받아 Codex 가 코드를 읽고 수정안 JSON 을 쓴다(파일을 바꿔도 버린다)
#   FIX : 승인한 안대로 Codex 가 고치고, 바뀐 것이 있으면 ops/fix-… 브랜치로 올린다. PR 은 서버가 연다
#
# 울타리(결정 50): Codex 는 플레이어 글이 섞인 지시를 받으니 속을 수 있다고 보고 가둔다.
#   - Codex 는 node 사용자(uid 1000)로 돈다. 비밀값(깃허브 토큰)은 root 인 이 스크립트에만 있고, 다른 사용자는 /proc 로도 못 읽는다
#   - 관리자 키는 아예 없다. 서버에는 깃허브 토큰에서 만든 러너 전용 키로만 말한다(일 가져가기와 결과 보내기만 됨)
#   - 저장소의 .git 은 root 소유라 Codex 가 훅이나 깃 설정을 못 심는다. 깃 인증은 명령 인자가 아니라 환경 변수로 넘긴다
#   - 일이 끝나면 node 사용자 프로그램을 전부 끈다(몰래 남겨 둔 프로그램이 다음 일을 엿보지 못하게)
#   - .github 폴더(깃허브 자동 실행 설정)를 바꾸면 올리지 않는다
set -u
API="${OPS_API:-http://app:8080}"
GH="${GITHUB_TOKEN:-}"
unset GITHUB_TOKEN
HOST_AUTH="${HOST_AUTH:-/host-codex/auth.json}"   # 맥 ~/.codex/auth.json 한 파일만 연결된다
CODEX_USER=node
CODEX_HOME_DIR=/home/node/.codex
TIMEOUT="${DEV_RUNNER_TIMEOUT:-1500}"
WORK="${DEV_RUNNER_WORK:-/work}"
GIT_BASE="${GIT_BASE:-https://github.com}"
LOGS="$WORK/logs"
mkdir -p "$WORK" "$LOGS"
chmod 711 "$WORK"; chmod 700 "$LOGS"
git config --global --add safe.directory '*'

say() { echo "$(date '+%m-%d %H:%M:%S') $*"; }
KEY=$(printf '%s' 'game-ops dev-runner' | openssl dgst -sha256 -hmac "$GH" -r 2>/dev/null | cut -d' ' -f1)

# 로그인 빌려 쓰기: 일마다 맥 것을 Codex 사용자 폴더로 복사하고, Codex 가 로그인을 새로 고쳤으면(그새 맥 쪽이 안 바뀐 경우만)
# 모양을 확인한 뒤 맥에 돌려놓는다. 돌려놓지 않으면 맥 Codex 가 옛 로그인으로 남아 로그아웃될 수 있다
auth_in() {
  [ -s "$HOST_AUTH" ] || return 1
  install -d -o "$CODEX_USER" -g "$CODEX_USER" -m 700 "$CODEX_HOME_DIR"
  install -o "$CODEX_USER" -g "$CODEX_USER" -m 600 "$HOST_AUTH" "$CODEX_HOME_DIR/auth.json" && AUTH_SUM=$(md5sum < "$HOST_AUTH")
}
auth_ok() { # 로그인 파일 모양: 작은 JSON, 아는 칸만
  [ "$(stat -c %s "$1" 2>/dev/null || echo 99999)" -lt 20000 ] || return 1
  jq -e 'type == "object" and ((keys - ["OPENAI_API_KEY","tokens","last_refresh","auth_mode"]) | length == 0)' "$1" >/dev/null 2>&1
}
auth_out() {
  local f="$CODEX_HOME_DIR/auth.json"
  [ -s "$f" ] || return 0
  cmp -s "$f" "$HOST_AUTH" && return 0
  [ "$(md5sum < "$HOST_AUTH")" = "$AUTH_SUM" ] || return 0
  if auth_ok "$f"; then cat "$f" > "$HOST_AUTH" && say "Codex 로그인 갱신을 맥에 반영"; else say "Codex 로그인 파일 모양이 이상해 맥에 돌려놓지 않음"; fi
}
# 깃 인증: 명령 인자에 넣으면 같은 컨테이너의 다른 사용자가 볼 수 있어 환경 변수로만 넘긴다
git_auth() {
  GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0="http.https://github.com/.extraheader" \
  GIT_CONFIG_VALUE_0="AUTHORIZATION: basic $(printf 'x-access-token:%s' "$GH" | base64 -w0)" \
    git -c core.hooksPath=/dev/null -c core.fsmonitor=false "$@"
}
gitq() { git -c core.hooksPath=/dev/null -c core.fsmonitor=false "$@"; }

report() { # id json — 서버가 업데이트 중일 수 있어 몇 분 동안 다시 보낸다. 보내기 전에 파일로 남긴다
  printf '%s' "$2" > "$LOGS/result-$1.json"
  local i
  for i in 1 2 3 4 5 6 7 8 9 10; do
    if curl -fsS -m 30 -X POST -H "X-Api-Key: $KEY" -H 'Content-Type: application/json' \
         --data-binary @"$LOGS/result-$1.json" "$API/api/admin/dev-jobs/$1/result" >/dev/null 2>&1; then
      rm -f "$LOGS/result-$1.json"; return 0
    fi
    sleep 30
  done
  say "결과 보내기 실패 #$1 (기록: $LOGS/result-$1.json)"
}
fail() { report "$1" "$(jq -n --arg e "$2" '{ok:false,error:$e}')"; say "실패 #$1: $2"; }
cleanup() { pkill -9 -u "$CODEX_USER" 2>/dev/null; rm -rf "$WORK"/job-* "$WORK"/prompt-* /tmp/* 2>/dev/null; find "$LOGS" -type f -mtime +7 -delete 2>/dev/null; true; }

[ -n "$GH" ] || { say "GITHUB_TOKEN 이 없어 쉰다"; sleep infinity; }
say "개발 AI 러너 시작 (Codex $(codex --version 2>/dev/null | tail -1))"
cleanup

while :; do
  job=$(curl -fsS -m 20 -X POST -H "X-Api-Key: $KEY" "$API/api/admin/dev-jobs/claim" 2>/dev/null || true)
  if [ -z "$job" ]; then sleep 15; continue; fi
  id=$(jq -r .id <<<"$job"); kind=$(jq -r .kind <<<"$job"); repo=$(jq -r .repo <<<"$job")
  branch=$(jq -r '.branch // empty' <<<"$job"); title=$(jq -r '.commitTitle // empty' <<<"$job")
  [[ "$id" =~ ^[0-9]+$ ]] || { say "이상한 일 번호: $id"; sleep 15; continue; }
  say "일 #$id $kind $repo"

  if ! auth_in; then
    fail "$id" "맥에서 Codex 로그인 파일을 못 찾았어요. 맥 터미널에서 codex login 을 한 번 하고 「다시 시도」를 눌러 주세요"; continue
  fi
  if ! [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]]; then fail "$id" "저장소 이름 형식 오류: $repo"; continue; fi
  if [ "$kind" = FIX ] && ! [[ "$branch" =~ ^ops/fix-[0-9]+-[a-z0-9-]+$ ]]; then fail "$id" "브랜치 이름 형식 오류"; continue; fi

  dir="$WORK/job-$id"; rm -rf "$dir"
  if ! git_auth clone --quiet --depth 50 "$GIT_BASE/$repo.git" "$dir" 2>"$LOGS/clone-$id.log"; then
    fail "$id" "저장소를 받지 못했어요: $(tail -1 "$LOGS/clone-$id.log")"; continue
  fi
  [ "$kind" = FIX ] && gitq -C "$dir" checkout --quiet -b "$branch"
  # 작업 폴더는 Codex 사용자에게, .git 은 root 에게(읽기만 됨)
  chown -R "$CODEX_USER:$CODEX_USER" "$dir"; chown -R root:root "$dir/.git"; chmod -R go-w "$dir/.git"
  printf '[safe]\n\tdirectory = *\n[core]\n\thooksPath = /dev/null\n' > /home/node/.gitconfig; chown "$CODEX_USER" /home/node/.gitconfig
  jq -r .prompt <<<"$job" > "$WORK/prompt-$id.txt"; chmod 644 "$WORK/prompt-$id.txt"
  out="$WORK/out-$id.txt"; : > "$out"; chown "$CODEX_USER" "$out"
  # 비밀값 없는 깨끗한 환경, 다른 사용자로. Codex 자체 격리는 컨테이너 안이라 끄고, 대신 위 울타리를 쓴다
  env -i HOME=/home/node PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin CODEX_HOME="$CODEX_HOME_DIR" LANG=C.UTF-8 \
    timeout "$TIMEOUT" runuser -u "$CODEX_USER" -- \
    codex exec --skip-git-repo-check --dangerously-bypass-approvals-and-sandbox -C "$dir" -o "$out" - \
    < "$WORK/prompt-$id.txt" > "$LOGS/codex-$id.log" 2>&1
  rc=$?
  pkill -9 -u "$CODEX_USER" 2>/dev/null
  auth_out
  if [ $rc -ne 0 ] || [ ! -s "$out" ]; then
    why=$(grep -iE "error|login|auth|limit" "$LOGS/codex-$id.log" | tail -2 | tr '\n' ' ' | cut -c1-300)
    [ $rc -eq 124 ] && why="$((TIMEOUT/60))분 안에 끝나지 않았어요"
    fail "$id" "개발 AI(Codex)가 실패했어요(코드 $rc). ${why:-로그: 러너 컨테이너 /work/logs}"
    cleanup; continue
  fi
  cp "$out" "$LOGS/out-$id.txt"

  if [ "$kind" = PLAN ]; then
    report "$id" "$(jq -n --rawfile o "$LOGS/out-$id.txt" '{ok:true,output:$o}')"
    say "수정안 보냄 #$id"
  else
    gitq -C "$dir" add -A
    files=$(gitq -C "$dir" diff --cached --name-only --no-renames | jq -R . | jq -s .)
    if [ "$(jq length <<<"$files")" = 0 ]; then
      report "$id" "$(jq -n --rawfile o "$LOGS/out-$id.txt" '{ok:true,output:$o,branch:null,files:[]}')"
    elif jq -e 'any(.[]; startswith(".github/") or . == ".gitmodules")' <<<"$files" >/dev/null; then
      fail "$id" "개발 AI가 손대면 안 되는 파일(깃허브 자동 실행 설정 등)을 바꿔서 올리지 않았어요"
    else
      gitq -C "$dir" -c user.name="game-ops dev AI" -c user.email="dev-ai@game-ops.local" commit --quiet --no-verify -m "$title" \
        -m "$(grep -E '^FIXED:' "$LOGS/out-$id.txt" | tail -1 | tr -cd '0-9,: FIXED')"
      if git_auth -C "$dir" push --quiet --force origin "HEAD:refs/heads/$branch" 2>"$LOGS/push-$id.log"; then
        report "$id" "$(jq -n --rawfile o "$LOGS/out-$id.txt" --arg b "$branch" --argjson f "$files" '{ok:true,output:$o,branch:$b,files:$f}')"
        say "고친 브랜치 올림 #$id $branch"
      else
        fail "$id" "브랜치를 올리지 못했어요(깃허브 토큰에 이 저장소 Contents 쓰기 권한 필요): $(tail -1 "$LOGS/push-$id.log" | cut -c1-200)"
      fi
    fi
  fi
  cleanup
done
