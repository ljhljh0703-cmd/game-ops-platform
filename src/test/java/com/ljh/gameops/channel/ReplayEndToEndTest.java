// 재현 코드 처음부터 끝까지 — 실제 게임에서 복사한 코드를 디스코드 대역 글로 넣고(이어 쓴 글 모으기 포함), 슬랙 대역이 받은 카드의
// 끝 줄 명령과 카드 댓글 파일이 짝인지 본다. 환경 변수 REPLAY_GAME_DIR(성좌 게임 저장소)가 있으면 그 파일을 reports/ 에 두고
// 카드의 명령을 그대로 돌려 「재현 성공」까지 본다. 결과는 build/replay-e2e/ 에 남긴다(카드 원문 · 파일 · 재생 출력)
package com.ljh.gameops.channel;

import com.ljh.gameops.IntegrationTest;
import com.ljh.gameops.channel.discord.DiscordInbound;
import com.ljh.gameops.channel.discord.DiscordMessageBuffer;
import com.ljh.gameops.channel.discord.DiscordReportHandler;
import com.ljh.gameops.channel.slack.SlackCards;
import com.ljh.gameops.channel.slack.SlackMessageStore;
import com.ljh.gameops.channel.slack.SlackReplayPoster;
import com.ljh.gameops.channel.slack.SlackWebApi;
import com.ljh.gameops.notify.NotificationType;
import com.ljh.gameops.notify.OutboxDispatcher;
import com.slack.api.model.block.ContextBlock;
import com.slack.api.model.block.composition.MarkdownTextObject;
import com.slack.api.util.json.GsonFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayEndToEndTest extends IntegrationTest {
    @Autowired DiscordReportHandler handler;
    @Autowired OutboxDispatcher dispatcher;
    @Autowired SlackMessageStore store;
    @Autowired org.springframework.context.ApplicationEventPublisher events;

    @Test
    void 글에서_카드로_카드_댓글_파일로_재생_명령까지() throws Exception {
        // 디스코드 대역: 봇 연결(DiscordGateway)이 만드는 것과 같은 글 두 줄을 이어 쓴 글 모으기에 넣는다(보통 한 제보로 합쳐짐)
        List<DiscordReportHandler.Reply> replies = new ArrayList<>();
        var buffer = new DiscordMessageBuffer(60_000, 120_000, in -> handler.onChannelMessageReply(in).ifPresent(replies::add));
        buffer.add(new DiscordInbound("msg:9001", "C_REPORT", "제보", "player-1", false, null,
                "6층 보스 앞에서 멈췄어요 설정에서 코드 복사했어요", null, "C_REPORT:9001"));
        buffer.add(new DiscordInbound("msg:9002", "C_REPORT", "제보", "player-1", false, null,
                "```\n" + ReplayCodeIntakeTest.code() + "\n```", null, "C_REPORT:9002"));
        buffer.flushAll();
        assertThat(replies).singleElement().satisfies(r -> assertThat(r.kind()).isEqualTo(DiscordReportHandler.Reply.Kind.NEW));
        long reportId = jdbc.queryForObject("select id from report where external_id = 'msg:9001'", Long.class);

        // 슬랙 대역: 알림 대기열을 보내면 FakeSender 가 받은 카드를 슬랙에 보낼 모양(SlackSender 와 같은 SlackCards.card)으로 그린다
        dispatcher.dispatchDue();
        var sent = sender.sent.stream().filter(n -> n.type() == NotificationType.NEW_ISSUE).findFirst().orElseThrow();
        var attachment = SlackCards.card(sent.card(), null);
        String json = GsonFactory.createSnakeCase().toJson(attachment);
        var ctx = attachment.getBlocks().stream().filter(b -> b instanceof ContextBlock).map(b -> (ContextBlock) b).findFirst().orElseThrow();
        String last = ((MarkdownTextObject) ctx.getElements().get(ctx.getElements().size() - 1)).getText();
        assertThat(last).isEqualTo("🎬 `node tools/replay-report.ts reports/" + reportId + ".txt` · 파일은 댓글");
        String command = last.substring(last.indexOf('`') + 1, last.lastIndexOf('`'));

        // 카드가 올라간 자리를 기억하고(SlackSender 가 하는 일), 파일 올리기 한 번
        store.remember(SlackMessageStore.Kind.ISSUE, sent.card().issueId(), "C_ISSUES", "1734000000.000100");
        Map<String, byte[]> files = new ConcurrentHashMap<>();
        SlackWebApi web = new SlackWebApi() {
            public boolean openView(String t, com.slack.api.model.view.View v) { return false; }
            public void updateCard(String c, String ts, com.ljh.gameops.notify.IssueCard card) {}
            public void updateRulesCard(String c, String ts, com.ljh.gameops.notify.RuleChangeCard card) {}
            public boolean publishHome(String u, com.slack.api.model.view.View v) { return false; }
            @Override public boolean postShot(String c, String ts, String name, byte[] data) {
                assertThat(c).isEqualTo("C_ISSUES");
                assertThat(ts).isEqualTo("1734000000.000100");
                files.put(name, data);
                return true;
            }
        };
        assertThat(new SlackReplayPoster(jdbc, web, events).tickAt(java.time.OffsetDateTime.now())).isEqualTo(1);

        // 카드의 명령이 가리키는 파일 이름 = 카드 댓글에 올라간 파일 이름
        String fileName = command.substring(command.lastIndexOf('/') + 1);
        assertThat(files).containsOnlyKeys(fileName);
        Path out = Path.of("build", "replay-e2e");
        Files.createDirectories(out.resolve("reports"));
        Files.write(out.resolve("reports").resolve(fileName), files.get(fileName));
        Files.writeString(out.resolve("card.json"), json, StandardCharsets.UTF_8);
        Files.writeString(out.resolve("command.txt"), command + "\n", StandardCharsets.UTF_8);
        assertThat(new String(files.get(fileName), StandardCharsets.US_ASCII)).isEqualTo(ReplayCodeIntakeTest.code() + "\n");

        // 게임 저장소가 있으면 사람이 할 일을 그대로: 받은 파일을 reports/ 에 두고 카드의 명령을 돌린다
        String game = System.getenv("REPLAY_GAME_DIR");
        if (game == null || game.isBlank()) return;
        Path reports = Path.of(game, "reports");
        Files.createDirectories(reports);
        Files.write(reports.resolve(fileName), files.get(fileName));
        Process p = new ProcessBuilder(command.split(" ")).directory(Path.of(game).toFile()).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        Files.writeString(out.resolve("replay-output.txt"), "$ " + command + "\n" + output + "exit " + exit + "\n", StandardCharsets.UTF_8);
        assertThat(output).contains("재현 성공");
        assertThat(exit).isZero();
    }
}
