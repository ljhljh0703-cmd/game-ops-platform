# 개발 AI 러너(결정 49, 50) — 서버에서 일을 받아 Codex 로 게임 저장소를 읽고(수정안) 고친다(브랜치 올리기).
# Codex 로그인은 맥의 ~/.codex/auth.json 을 빌려 쓴다(ChatGPT 계정 로그인이라 건당 비용 없음).
# 스크립트는 root 로, Codex 는 node 사용자(uid 1000)로 돈다(울타리는 dev-runner.sh 머리말)
FROM node:22-bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends git curl jq ca-certificates ripgrep python3 openssl procps util-linux \
    && rm -rf /var/lib/apt/lists/*
RUN npm config set fetch-retries 5 && npm config set fetch-retry-maxtimeout 120000 \
    && npm install -g @openai/codex && npm cache clean --force
WORKDIR /work
COPY deploy/dev-runner.sh /usr/local/bin/dev-runner.sh
ENTRYPOINT ["bash", "/usr/local/bin/dev-runner.sh"]
