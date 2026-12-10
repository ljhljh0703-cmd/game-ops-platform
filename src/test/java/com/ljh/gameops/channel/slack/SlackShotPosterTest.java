// 제보 그림을 슬랙 카드 댓글로 — 디스코드 첨부만 받고, 같은 그림은 두 번 올리지 않고, 합쳐진 제보의 그림도 같은 카드에 붙인다
package com.ljh.gameops.channel.slack;

import com.ljh.gameops.IntegrationTest;
import com.ljh.gameops.channel.discord.DiscordInbound;
import com.ljh.gameops.channel.discord.DiscordReportHandler;
import com.ljh.gameops.notify.IssueCardFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SlackShotPosterTest extends IntegrationTest {
    @Autowired DiscordReportHandler handler;
    @Autowired IssueCardFactory cards;

    private DiscordInbound msg(String id, String content, String attachments) {
        return new DiscordInbound("msg:" + id, "C_REPORT", null, "user-" + id, false, null, content, attachments, "C_REPORT:" + id);
    }

    record Post(String channel, String ts, String name, int size) {}

    private SlackShotPoster poster(List<Post> posts, List<String> fetched) {
        SlackWebApi web = new SlackWebApi() {
            public boolean openView(String t, com.slack.api.model.view.View v) { return false; }
            public void updateCard(String c, String ts, com.ljh.gameops.notify.IssueCard card) {}
            public void updateRulesCard(String c, String ts, com.ljh.gameops.notify.RuleChangeCard card) {}
            public boolean publishHome(String u, com.slack.api.model.view.View v) { return false; }
            @Override public boolean postShot(String c, String ts, String name, byte[] data) {
                posts.add(new Post(c, ts, name, data.length));
                return true;
            }
        };
        var p = new SlackShotPoster(jdbc, cards, web);
        p.fetcher = url -> {
            fetched.add(url);
            if (url.contains("gone")) throw new IllegalStateException("응답 404");
            return new byte[]{1, 2, 3};
        };
        return p;
    }

    @Test
    void 디스코드_그림만_카드_댓글로_한_번씩_올린다() {
        var first = handler.onChannelMessageReply(msg("1", "좌 상단 뭔지 안알려줌",
                "https://cdn.discordapp.com/attachments/1/2/a.png\nhttps://evil.example/x.png")).orElseThrow();
        List<Post> posts = new ArrayList<>();
        List<String> fetched = new ArrayList<>();
        var p = poster(posts, fetched);

        assertThat(p.postFor(first.issueId(), "C1", "100.1")).isEqualTo(1);
        assertThat(fetched).containsExactly("https://cdn.discordapp.com/attachments/1/2/a.png");
        assertThat(posts).containsExactly(new Post("C1", "100.1", "issue-" + first.issueId() + "-1.png", 3));

        // 다시 돌아도 같은 그림은 안 올린다
        assertThat(p.postFor(first.issueId(), "C1", "100.1")).isZero();
        assertThat(posts).hasSize(1);
    }

    @Test
    void 합쳐진_제보의_그림도_같은_카드에_붙이고_닫힌_주소는_다시_시도하지_않는다() {
        var first = handler.onChannelMessageReply(msg("10", "전투 끝나도 채팅방 남아있었음 좋겠음",
                "https://cdn.discordapp.com/attachments/1/2/gone.png")).orElseThrow();
        handler.onReplyMessage(msg("11", "이것도 봐 주세요", "https://cdn.discordapp.com/attachments/1/3/b.jpg"), "10");
        List<Post> posts = new ArrayList<>();
        List<String> fetched = new ArrayList<>();
        var p = poster(posts, fetched);

        assertThat(p.postFor(first.issueId(), "C1", "200.1")).isEqualTo(1);
        assertThat(posts).extracting(Post::name).containsExactly("issue-" + first.issueId() + "-1.jpg");
        assertThat(p.postFor(first.issueId(), "C1", "200.1")).isZero();
        assertThat(fetched).hasSize(2); // 닫힌 주소는 한 번만 시도
    }
}
