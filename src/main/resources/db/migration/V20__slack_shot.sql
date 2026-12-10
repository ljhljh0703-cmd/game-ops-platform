-- 슬랙 카드 댓글로 올린 제보 그림 — 디스코드 첨부 주소는 하루쯤 지나면 닫혀서, 받은 그림을 카드 댓글에 파일로 남긴다.
-- 같은 그림을 두 번 올리지 않게 이슈와 주소로 기억한다. 받기에 실패한 주소도 남겨 다시 시도하지 않는다(ok=false).
CREATE TABLE slack_shot (
    issue_id   BIGINT       NOT NULL,
    url        TEXT         NOT NULL,
    ok         BOOLEAN      NOT NULL,
    posted_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (issue_id, url)
);
