-- 제보 재현 코드(성좌 게임 「제보 코드 복사」) — 글에서 찾은 코드 조각을 한 줄에 하나 둔다. 나눈 코드는 같은 사람의 뒤 조각이 오면 더한다.
-- 원문(body)은 그대로 둔다. 분류·묶기·개발 지시서에는 코드를 뺀 글을 쓴다(ReplayCode).
ALTER TABLE report ADD COLUMN replay_code TEXT;

-- 카드 댓글로 올린 재현 코드 파일(kind=FILE)과, 조각이 덜 모인 채 10분이 지나 카드를 다시 그린 것(kind=EXPIRED). 한 번씩만 한다.
CREATE TABLE slack_replay (
    report_id  BIGINT       NOT NULL,
    kind       TEXT         NOT NULL,
    posted_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (report_id, kind)
);
