// 슬랙 이슈 카드의 재현 코드 한 줄 — 있으면 맥락 줄 맨 끝에 한 줄, 없으면 지금 카드와 한 글자도 다르지 않다
package com.ljh.gameops.channel.slack;

import com.ljh.gameops.issue.Category;
import com.ljh.gameops.issue.IssueStatus;
import com.ljh.gameops.issue.Severity;
import com.ljh.gameops.notify.IssueCard;
import com.ljh.gameops.report.SourceChannel;
import com.slack.api.model.block.ContextBlock;
import com.slack.api.model.block.composition.MarkdownTextObject;
import com.slack.api.util.json.GsonFactory;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SlackCardsReplayTest {
    private static IssueCard card(String replay) {
        return new IssueCard(12, "성좌", "새 이슈", "6층 보스 앞에서 멈췄어요", "6층 보스 앞에서 멈췄어요", Category.CRASH, Severity.HIGH,
                IssueStatus.OPEN, 1, null, null, SourceChannel.DISCORD, OffsetDateTime.of(2026, 12, 21, 1, 0, 0, 0, ZoneOffset.UTC),
                null, null, null, null, null, replay);
    }

    private static List<String> context(IssueCard c) {
        var ctx = (ContextBlock) SlackCards.blocks(c, null).stream().filter(b -> b instanceof ContextBlock).findFirst().orElseThrow();
        return ctx.getElements().stream().map(e -> ((MarkdownTextObject) e).getText()).toList();
    }

    @Test
    void 재현_코드_한_줄은_맥락_줄_맨_끝() {
        String line = "🎬 `node tools/replay-report.ts reports/57.txt` · 파일은 댓글";
        assertThat(context(card(line))).containsExactly("🧪 재현 정보 없음", "디스코드 · 처음 12/21 10:00", line);
        assertThat(context(card("🎬 조각 1/2 받음"))).last().isEqualTo("🎬 조각 1/2 받음");
        assertThat(context(card("🎬 코드 확인 필요"))).last().isEqualTo("🎬 코드 확인 필요");
    }

    @Test
    void 코드가_없으면_예전_모양_그대로() {
        var before = new IssueCard(12, "성좌", "새 이슈", "6층 보스 앞에서 멈췄어요", "6층 보스 앞에서 멈췄어요", Category.CRASH, Severity.HIGH,
                IssueStatus.OPEN, 1, null, null, SourceChannel.DISCORD, OffsetDateTime.of(2026, 12, 21, 1, 0, 0, 0, ZoneOffset.UTC), null);
        var gson = GsonFactory.createSnakeCase();
        assertThat(gson.toJson(SlackCards.card(card(null), null))).isEqualTo(gson.toJson(SlackCards.card(before, null)));
        assertThat(context(card(null))).containsExactly("🧪 재현 정보 없음", "디스코드 · 처음 12/21 10:00");
    }
}
