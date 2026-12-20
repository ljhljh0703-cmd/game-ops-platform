// 재현 코드 파일을 슬랙 카드 댓글로 — 카드 끝에는 「node tools/replay-report.ts reports/<제보 번호>.txt」 한 줄만 적히고,
// 그 파일(<제보 번호>.txt, 조각마다 한 줄)은 카드 댓글에 올린다. 사람은 파일을 받아 게임 저장소 reports/ 에 두고 그 명령을 돌린다.
// 글자를 복사해 붙이면 한 글자만 빠져도 코드가 깨지고 나눈 조각을 빠뜨리기 쉬워, 받은 그대로 쓰는 파일로 준다(제보 그림 올리기와 같은 길).
// 나눈 코드가 덜 모인 채 처음 조각부터 10분이 지나면 카드를 한 번 다시 그린다(「조각 1/2 받음」 → 「코드 확인 필요」).
// 1분마다 최근 이틀 안 제보만 본다. 코드는 슬랙 카드 댓글 말고 다른 곳으로 보내지 않는다.
package com.ljh.gameops.channel.slack;

import com.ljh.gameops.notify.IssueChanged;
import com.ljh.gameops.report.ReplayCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

@Component
public class SlackReplayPoster {
    private static final Logger log = LoggerFactory.getLogger(SlackReplayPoster.class);

    private final JdbcTemplate jdbc;
    private final SlackWebApi web;
    private final ApplicationEventPublisher events;

    public SlackReplayPoster(JdbcTemplate jdbc, SlackWebApi web, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.web = web;
        this.events = events;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void tick() {
        try {
            tickAt(OffsetDateTime.now());
        } catch (RuntimeException e) {
            log.warn("재현 코드 파일 올리기 순회 실패: {}", e.getMessage());
        }
    }

    /** 한 번 돈다(now = 10분 셈의 기준 시각). 올린 파일 수를 돌려준다 */
    public int tickAt(OffsetDateTime now) {
        var rows = jdbc.queryForList("""
                SELECT r.id, r.replay_code, r.received_at, l.issue_id FROM report r
                JOIN issue_report l ON l.report_id = r.id
                WHERE r.replay_code IS NOT NULL AND r.received_at > now() - interval '2 days'
                ORDER BY r.id
                """);
        int posted = 0;
        for (var r : rows) {
            long reportId = ((Number) r.get("id")).longValue();
            long issueId = ((Number) r.get("issue_id")).longValue();
            ReplayCode.State s = ReplayCode.read((String) r.get("replay_code"));
            if (s instanceof ReplayCode.Complete c) {
                if (done(reportId, "FILE")) continue;
                var card = jdbc.queryForList("""
                        SELECT channel, ts FROM slack_message WHERE kind = 'ISSUE' AND ref_id = ? ORDER BY updated_at LIMIT 1
                        """, issueId);
                if (card.isEmpty()) continue; // 카드가 아직 안 올라갔다. 다음 순회에
                // 슬랙 올리기 실패(권한 없음 등)는 기억하지 않고 다음 순회에 다시 한다
                if (!web.postShot((String) card.get(0).get("channel"), (String) card.get(0).get("ts"), ReplayCode.fileName(reportId),
                        c.fileText().getBytes(StandardCharsets.US_ASCII))) continue;
                mark(reportId, "FILE");
                posted++;
            } else if (s instanceof ReplayCode.Partial) {
                OffsetDateTime first = at(r.get("received_at"), now);
                if (ReplayCode.waiting(first, now) || done(reportId, "EXPIRED")) continue;
                mark(reportId, "EXPIRED");
                events.publishEvent(IssueChanged.counts(issueId));
            }
        }
        return posted;
    }

    private static OffsetDateTime at(Object v, OffsetDateTime now) {
        if (v instanceof OffsetDateTime t) return t;
        if (v instanceof java.sql.Timestamp t) return t.toInstant().atOffset(now.getOffset());
        throw new IllegalStateException("받은 시각을 못 읽음: " + v);
    }

    private boolean done(long reportId, String kind) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM slack_replay WHERE report_id = ? AND kind = ?", Integer.class, reportId, kind);
        return n != null && n > 0;
    }

    private void mark(long reportId, String kind) {
        jdbc.update("INSERT INTO slack_replay (report_id, kind) VALUES (?, ?) ON CONFLICT DO NOTHING", reportId, kind);
    }
}
