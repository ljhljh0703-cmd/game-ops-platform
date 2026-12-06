-- PR 을 열 때의 브랜치 끝 커밋(결정 50). 합치기는 이 커밋일 때만 한다
ALTER TABLE dev_fix ADD COLUMN pr_sha VARCHAR(64);
