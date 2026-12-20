// 제보 글의 재현 코드 — 한 글 코드, 나눈 코드(순서 바뀜·글타래·답글), 한 글자 틀린 코드, 코드 없는 글, 조각 하나만 온 채 10분.
// 카드 끝 한 줄과, 분류·묶기·개발 지시서 글에 코드가 안 들어가는지, 카드 댓글에 파일이 한 번 올라가는지(실제 게임에서 복사한 코드로)
package com.ljh.gameops.channel;

import com.ljh.gameops.IntegrationTest;
import com.ljh.gameops.channel.discord.DiscordInbound;
import com.ljh.gameops.channel.discord.DiscordReportHandler;
import com.ljh.gameops.channel.slack.SlackMessageStore;
import com.ljh.gameops.classify.IssueClassifier;
import com.ljh.gameops.feedback.FeedbackService;
import com.ljh.gameops.issue.Category;
import com.ljh.gameops.notify.IssueCardFactory;
import com.ljh.gameops.report.ReplayCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayCodeIntakeTest extends IntegrationTest {
    @Autowired DiscordReportHandler handler;
    @Autowired IssueCardFactory cards;
    @Autowired IssueClassifier classifier;
    @Autowired FeedbackService feedback;

    /** 실제 게임 설정 창에서 복사한 코드와, 같은 코드를 게임 방식으로 둘로 나눈 조각 */
    static String code() { return lines("replay/game-code.txt").get(0); }
    static String part(int i) { return lines("replay/game-code-parts.txt").get(i - 1); }

    static List<String> lines(String resource) {
        try (var in = ReplayCodeIntakeTest.class.getClassLoader().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> l.startsWith("SZ1:")).toList();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private DiscordInbound msg(String id, String author, String content) {
        return msg(id, author, content, "C_REPORT");
    }

    /** @param where 글이 올라온 실제 채널(글타래면 글타래 ID). 제보 채널은 C_REPORT */
    private DiscordInbound msg(String id, String author, String content, String where) {
        return new DiscordInbound("msg:" + id, "C_REPORT", null, author, false, null, content, null, where + ":" + id);
    }

    private long reportId(String id) {
        return jdbc.queryForObject("select id from report where external_id = ?", Long.class, "msg:" + id);
    }

    private long reports() {
        return jdbc.queryForObject("select count(*) from report", Long.class);
    }

    private void olderThanTenMinutes(String id) {
        jdbc.update("update report set received_at = now() - interval '11 minutes' where external_id = ?", "msg:" + id);
    }

    @Test
    void 한_글_코드는_원문을_그대로_두고_카드_끝에_재생_명령() {
        String body = "6층 보스 앞에서 멈췄어요\n```\n" + code() + "\n```\n폰으로 했어요";
        var r = handler.onChannelMessageReply(msg("1", "user-1", body)).orElseThrow();
        long id = reportId("1");
        assertThat(jdbc.queryForObject("select body from report where id = ?", String.class, id)).isEqualTo(body);
        assertThat(jdbc.queryForObject("select replay_code from report where id = ?", String.class, id)).isEqualTo(code());
        var card = cards.current(r.issueId());
        assertThat(card.replay()).isEqualTo("🎬 `node tools/replay-report.ts reports/" + id + ".txt` · 파일은 댓글");
        assertThat(card.quote()).isEqualTo("6층 보스 앞에서 멈췄어요\n\n폰으로 했어요");
        // 제목·묶기 글에도 코드가 없다
        assertThat(card.title()).isEqualTo("6층 보스 앞에서 멈췄어요");
        assertThat(jdbc.queryForObject("select normalized_text from issue where id = ?", String.class, r.issueId())).doesNotContain("sz1");
    }

    @Test
    void 둘로_나눈_코드는_순서가_바뀌어도_같은_사람의_뒤_조각을_모은다() {
        var first = handler.onChannelMessageReply(msg("1", "user-1", "전투 끝나고 멈춤\n" + part(2))).orElseThrow();
        assertThat(cards.current(first.issueId()).replay()).isEqualTo("🎬 조각 1/2 받음");

        // 앞 조각만 따로 올린 글: 새 제보도 답장도 없이 앞 제보에 더한다
        assertThat(handler.onChannelMessageReply(msg("2", "user-1", "```" + part(1) + "```"))).isEmpty();
        assertThat(reports()).isEqualTo(1);
        long id = reportId("1");
        assertThat(cards.current(first.issueId()).replay()).isEqualTo("🎬 `node tools/replay-report.ts reports/" + id + ".txt` · 파일은 댓글");
        assertThat(ReplayCode.read(jdbc.queryForObject("select replay_code from report where id = ?", String.class, id)))
                .isEqualTo(new ReplayCode.Complete("11b81b80", part(1) + "\n" + part(2) + "\n"));
    }

    @Test
    void 다른_사람의_조각은_모으지_않는다() {
        var first = handler.onChannelMessageReply(msg("1", "user-1", "멈춤 " + part(1))).orElseThrow();
        assertThat(handler.onChannelMessageReply(msg("2", "user-2", part(2)))).isPresent();
        assertThat(reports()).isEqualTo(2);
        assertThat(cards.current(first.issueId()).replay()).isEqualTo("🎬 조각 1/2 받음");
    }

    @Test
    void 한_글자_틀린_코드는_코드_확인_필요() {
        String c = code();
        int at = c.length() - 5;
        String wrong = c.substring(0, at) + (c.charAt(at) == 'A' ? 'B' : 'A') + c.substring(at + 1);
        var r = handler.onChannelMessageReply(msg("1", "user-1", "멈춤\n" + wrong)).orElseThrow();
        assertThat(cards.current(r.issueId()).replay()).isEqualTo("🎬 코드 확인 필요");
    }

    @Test
    void 코드_없는_글의_카드는_그대로() {
        var r = handler.onChannelMessageReply(msg("1", "user-1", "보스 웨이브에서 튕겨요ㅠ")).orElseThrow();
        var card = cards.current(r.issueId());
        assertThat(card.replay()).isNull();
        assertThat(card.quote()).isEqualTo("보스 웨이브에서 튕겨요ㅠ");
        assertThat(jdbc.queryForObject("select replay_code from report", String.class)).isNull();
    }

    @Test
    void 조각_하나만_온_채_10분이_지나면_코드_확인_필요_뒤늦은_조각은_따로() {
        var first = handler.onChannelMessageReply(msg("1", "user-1", "멈춤 " + part(1))).orElseThrow();
        olderThanTenMinutes("1");
        assertThat(cards.current(first.issueId()).replay()).isEqualTo("🎬 코드 확인 필요");
        // 글타래가 아닌 곳에 10분 뒤 온 조각은 모으지 않는다(새 제보로 받는다)
        assertThat(handler.onChannelMessageReply(msg("2", "user-1", part(2)))).isPresent();
        assertThat(reports()).isEqualTo(2);
    }

    @Test
    void 같은_글타래의_조각은_10분이_지나도_모은다() {
        var first = handler.onChannelMessageReply(msg("1", "user-1", "멈춤 " + part(1), "T9")).orElseThrow();
        olderThanTenMinutes("1");
        assertThat(handler.onChannelMessageReply(msg("2", "user-1", part(2), "T9"))).isEmpty();
        assertThat(cards.current(first.issueId()).replay()).startsWith("🎬 `node tools/replay-report.ts");
    }

    @Test
    void 자기_제보에_답글로_단_뒤_조각도_모은다() {
        var first = handler.onChannelMessageReply(msg("1", "user-1", "멈춤 " + part(1))).orElseThrow();
        handler.onReplyMessage(msg("2", "user-2", part(2)), "1");
        assertThat(cards.current(first.issueId()).replay()).isEqualTo("🎬 조각 1/2 받음");
        handler.onReplyMessage(msg("3", "user-1", part(2)), "1");
        assertThat(cards.current(first.issueId()).replay()).startsWith("🎬 `node tools/replay-report.ts reports/" + reportId("1"));
        // 재현 순서 칸에도 코드는 안 들어간다
        assertThat(jdbc.queryForObject("select coalesce(repro_steps, '') from report where id = ?", String.class, reportId("1"))).doesNotContain("SZ1:");
    }

    @Test
    void 분류_묶기_개발_지시서_글에_코드가_안_들어간다() {
        // 코드 본문에 분류 규칙 낱말(crash·freeze)이 들어 있는 코드. 코드째 분류하면 크래시가 된다
        String body = "crashcrashfreeze";
        String withCode = "의견 남겨요\nSZ1:" + ReplayCode.crc32(body) + ":" + body;
        assertThat(classifier.classify("gemtower", withCode).category()).isEqualTo(Category.CRASH);

        var r = handler.onChannelMessageReply(msg("1", "user-1", withCode)).orElseThrow();
        assertThat(r.category()).isEqualTo(classifier.classify("gemtower", "의견 남겨요").category()).isNotEqualTo(Category.CRASH);
        assertThat(jdbc.queryForObject("select normalized_text from issue where id = ?", String.class, r.issueId())).doesNotContain("crash");
        // AI 정리·개발 지시서로 가는 글
        assertThat(feedback.recent("gemtower", 1, 10)).singleElement()
                .satisfies(i -> assertThat(i.body()).isEqualTo("의견 남겨요"));
    }

    record Post(String channel, String ts, String name, String text) {}

    @Autowired SlackMessageStore store;
    @Autowired org.springframework.context.ApplicationEventPublisher events;

    private com.ljh.gameops.channel.slack.SlackReplayPoster poster(List<Post> posts) {
        var web = new com.ljh.gameops.channel.slack.SlackWebApi() {
            public boolean openView(String t, com.slack.api.model.view.View v) { return false; }
            public void updateCard(String c, String ts, com.ljh.gameops.notify.IssueCard card) {}
            public void updateRulesCard(String c, String ts, com.ljh.gameops.notify.RuleChangeCard card) {}
            public boolean publishHome(String u, com.slack.api.model.view.View v) { return false; }
            @Override public boolean postShot(String c, String ts, String name, byte[] data) {
                posts.add(new Post(c, ts, name, new String(data, StandardCharsets.US_ASCII)));
                return true;
            }
        };
        return new com.ljh.gameops.channel.slack.SlackReplayPoster(jdbc, web, events);
    }

    @Test
    void 다_모인_코드는_카드_댓글에_파일로_한_번_덜_모인_채_10분이면_카드를_다시_그린다() {
        var done = handler.onChannelMessageReply(msg("1", "user-1", "멈춤\n" + code())).orElseThrow();
        var half = handler.onChannelMessageReply(msg("2", "user-2", "튕김\n" + part(1))).orElseThrow();
        store.remember(SlackMessageStore.Kind.ISSUE, done.issueId(), "C1", "100.1");
        store.remember(SlackMessageStore.Kind.ISSUE, half.issueId(), "C1", "100.2");
        List<Post> posts = new java.util.ArrayList<>();
        var p = poster(posts);

        assertThat(p.tickAt(java.time.OffsetDateTime.now())).isEqualTo(1);
        assertThat(posts).containsExactly(new Post("C1", "100.1", reportId("1") + ".txt", code() + "\n"));
        assertThat(p.tickAt(java.time.OffsetDateTime.now())).isZero(); // 두 번 올리지 않는다
        assertThat(jdbc.queryForObject("select count(*) from slack_replay where kind = 'EXPIRED'", Long.class)).isZero();

        olderThanTenMinutes("2");
        p.tickAt(java.time.OffsetDateTime.now());
        assertThat(jdbc.queryForObject("select report_id from slack_replay where kind = 'EXPIRED'", Long.class)).isEqualTo(reportId("2"));
        assertThat(cards.current(half.issueId()).replay()).isEqualTo("🎬 코드 확인 필요");
        assertThat(posts).hasSize(1);
    }
}
