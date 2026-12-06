// 매주 정해진 시각에 게임마다 주간 보고를 알림 대기열에 넣는다
package com.ljh.gameops.report;

import com.ljh.gameops.game.Game;
import com.ljh.gameops.game.GameRepository;
import com.ljh.gameops.notify.NotificationType;
import com.ljh.gameops.notify.OutboxService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

@Component
public class WeeklyReportJob {
    private final GameRepository games;
    private final WeeklyReportService service;
    private final OutboxService outbox;
    private final Clock clock;
    private final ZoneId zone;

    public WeeklyReportJob(GameRepository games, WeeklyReportService service, OutboxService outbox, Clock clock,
                           @Value("${gameops.weekly-report.zone}") String zone) {
        this.games = games;
        this.service = service;
        this.outbox = outbox;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    @Scheduled(cron = "${gameops.weekly-report.cron}", zone = "${gameops.weekly-report.zone}")
    public void run() {
        enqueueAll();
    }

    /** 지난 7일(오늘 0시 기준)을 보고한다. 이번에 새로 넣은 게임 수를 돌려준다(이미 넣은 주는 건너뜀). */
    public int enqueueAll() {
        LocalDate today = ZonedDateTime.now(clock.withZone(zone)).toLocalDate();
        int n = 0;
        for (Game g : games.findAll()) if (enqueue(g, today)) n++;
        return n;
    }

    private boolean enqueue(Game g, LocalDate end) {
        OffsetDateTime to = end.atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime from = end.minusDays(7).atStartOfDay(zone).toOffsetDateTime();
        String text = service.build(g.getCode(), from, to);
        String dedupe = "weekly:" + g.getCode() + ":" + end;
        return outbox.enqueueOnce(NotificationType.WEEKLY_REPORT, Map.of("gameCode", g.getCode(), "text", text), dedupe);
    }

    /** 맥이 꺼져 있어 월요일 보고를 놓쳤으면 켜질 때와 3시간마다 따라잡는다. 최근 3주까지, 보고를 한 번이라도 보낸 적 있는 게임만
     *  (처음 설치한 서버가 지난 보고를 한꺼번에 쏟지 않게). 기간은 그 주 월요일 0시로 고정. 새로 넣은 수 */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Scheduled(initialDelay = 3 * 3600_000L, fixedDelay = 3 * 3600_000L)
    public int catchUp() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(zone));
        LocalDate monday = now.toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if (now.isBefore(monday.atTime(9, 0).atZone(zone))) monday = monday.minusWeeks(1);
        int n = 0;
        for (Game g : games.findAll()) {
            if (!outbox.hasDedupePrefix("weekly:" + g.getCode() + ":")) continue;
            for (int w = 2; w >= 0; w--) if (enqueue(g, monday.minusWeeks(w))) n++;
        }
        return n;
    }
}
