// 제보 재현 코드 — 성좌 게임 「제보 코드 복사」가 만든 글자열을 제보 글에서 찾고, 나눈 조각을 맞추고, 검사값을 본다.
// 모양은 게임 저장소 view/kit/replay-codec.ts 와 같다: SZ1:<본문 crc32 8자리>:<본문>, 나눈 코드는 SZ1:<8자리>:<번호>/<조각 수>:<조각>.
// 운영봇은 코드를 풀지도 재생하지도 않는다(재생은 사람이 게임 저장소에서 node tools/replay-report.ts 로).
// 분류·묶기·번역·개발 지시서에는 코드 글자열을 뺀 글을 쓴다(긴 글자열이 분류를 흐리지 않게, 코드가 바깥 AI 로 나가지 않게). 원문은 그대로 둔다.
package com.ljh.gameops.report;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

public final class ReplayCode {
    /** 지시서의 식 그대로. 코드 펜스·줄바꿈·앞뒤 말이 섞여도 이 식으로 뽑는다 */
    static final Pattern PART = Pattern.compile("SZ1:([0-9a-f]{8}):(?:(\\d+)/(\\d+):)?([A-Za-z0-9_-]+)");
    /** 같은 글타래가 아니면 나눈 조각을 이 시간 안에 온 것끼리만 모은다 */
    public static final Duration GATHER = Duration.ofMinutes(10);
    static final int MAX_PARTS = 99;

    private ReplayCode() {}

    /** 글에서 찾은 코드 한 조각. 나누지 않은 코드는 split 이 false 이고 index·count 가 0 */
    public record Part(String crc, boolean split, int index, int count, String body, String text) {}

    /** 모은 조각의 상태. 코드가 없으면 null */
    public sealed interface State permits Complete, Partial, Damaged {}

    /** @param fileText 재생 명령에 넣을 파일 내용(조각마다 한 줄) */
    public record Complete(String crc, String fileText) implements State {}

    public record Partial(String crc, int got, int count) implements State {}

    public record Damaged() implements State {}

    public static List<Part> find(String text) {
        List<Part> out = new ArrayList<>();
        if (text == null || !text.contains("SZ1:")) return out;
        Matcher m = PART.matcher(text);
        while (m.find()) {
            boolean split = m.group(2) != null;
            int i = split ? parse(m.group(2)) : 0, n = split ? parse(m.group(3)) : 0;
            out.add(new Part(m.group(1), split, i, n, m.group(4), m.group()));
        }
        return out;
    }

    private static int parse(String digits) {
        return digits.length() > 3 ? -1 : Integer.parseInt(digits);
    }

    public static boolean has(String text) {
        return !find(text).isEmpty();
    }

    /** 코드 글자열을 뺀 글. 코드가 없으면 받은 글 그대로(한 글자도 바꾸지 않는다) */
    public static String strip(String text) {
        if (!has(text)) return text;
        String s = PART.matcher(text).replaceAll("");
        s = s.replaceAll("```[A-Za-z]*\\s*```", "").replaceAll("`\\s*`", "");
        s = s.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n");
        return s.strip();
    }

    /** 게임과 같은 검사값: 본문 글자(64진, 영숫자와 -_)의 crc32, 소문자 16진 8자리 */
    public static String crc32(String body) {
        CRC32 c = new CRC32();
        c.update(body.getBytes(StandardCharsets.US_ASCII));
        return String.format("%08x", c.getValue());
    }

    /** 저장해 둔 조각들(한 줄에 하나)의 상태. 조각이 하나도 없으면 null */
    public static State read(String stored) {
        List<Part> parts = distinct(find(stored));
        if (parts.isEmpty()) return null;
        Part first = parts.get(0);
        for (Part p : parts) {
            if (!p.crc().equals(first.crc()) || p.split() != first.split() || p.count() != first.count()) return new Damaged();
        }
        if (!first.split()) {
            if (parts.size() > 1) return new Damaged();
            return crc32(first.body()).equals(first.crc()) ? new Complete(first.crc(), first.text() + "\n") : new Damaged();
        }
        int n = first.count();
        if (n < 1 || n > MAX_PARTS) return new Damaged();
        String[] pieces = new String[n];
        String[] lines = new String[n];
        int got = 0;
        for (Part p : parts) {
            if (p.index() < 1 || p.index() > n) return new Damaged();
            String before = pieces[p.index() - 1];
            if (before != null && !before.equals(p.body())) return new Damaged();
            if (before == null) got++;
            pieces[p.index() - 1] = p.body();
            lines[p.index() - 1] = p.text();
        }
        if (got < n) return new Partial(first.crc(), got, n);
        String body = String.join("", pieces);
        return crc32(body).equals(first.crc()) ? new Complete(first.crc(), String.join("\n", lines) + "\n") : new Damaged();
    }

    /** 처음 받은 글의 조각을 저장할 모양으로(한 줄에 하나, 같은 조각은 한 번). 코드가 없으면 null */
    public static String store(List<Part> parts) {
        List<Part> d = distinct(parts);
        if (d.isEmpty()) return null;
        List<String> lines = new ArrayList<>();
        for (Part p : d) lines.add(p.text());
        return String.join("\n", lines);
    }

    /**
     * 뒤에 온 조각을 덜 모인 코드에 더한 모양. 같은 8자리·같은 조각 수의 나눈 조각만 더한다.
     * 더할 수 없으면(이미 다 모였거나 손상됐거나 다른 코드) null
     */
    public static String join(String stored, List<Part> more) {
        if (!(read(stored) instanceof Partial p) || more.isEmpty()) return null;
        for (Part m : more) {
            if (!m.split() || !m.crc().equals(p.crc()) || m.count() != p.count()) return null;
        }
        List<Part> all = new ArrayList<>(find(stored));
        all.addAll(more);
        List<Part> d = distinct(all);
        d.sort(Comparator.comparingInt(Part::index));
        return store(d);
    }

    /** 덜 모인 코드가 아직 뒤 조각을 기다리는가(처음 글부터 10분 안) */
    public static boolean waiting(OffsetDateTime firstAt, OffsetDateTime now) {
        return firstAt != null && now.isBefore(firstAt.plus(GATHER));
    }

    /**
     * 카드 끝 한 줄. 다 모이면 재생 명령(파일은 카드 댓글에 올린다), 모으는 중이면 「조각 i/n 받음」,
     * 검사값이 안 맞거나 조각이 안 맞거나 10분이 지나도 덜 모였으면 「코드 확인 필요」
     */
    public static String cardLine(long reportId, State s, boolean waiting) {
        if (s instanceof Complete) return "🎬 `" + command(reportId) + "` · 파일은 댓글";
        if (s instanceof Partial p && waiting) return "🎬 조각 " + p.got() + "/" + p.count() + " 받음";
        return "🎬 코드 확인 필요";
    }

    public static String command(long reportId) {
        return "node tools/replay-report.ts reports/" + reportId + ".txt";
    }

    public static String fileName(long reportId) {
        return reportId + ".txt";
    }

    /** 이슈에 묶인 제보들 가운데 카드에 보일 하나: 다 모인 코드 중 가장 늦은 것, 없으면 코드가 있는 가장 늦은 제보. 없으면 null */
    public static String cardLine(List<Report> reports, OffsetDateTime now) {
        Report pick = null;
        State picked = null;
        for (Report r : reports) {
            State s = read(r.getReplayCode());
            if (s == null) continue;
            boolean done = s instanceof Complete, pickedDone = picked instanceof Complete;
            boolean better = pick == null || (done && !pickedDone) || (done == pickedDone && r.getId() > pick.getId());
            if (better) { pick = r; picked = s; }
        }
        return pick == null ? null : cardLine(pick.getId(), picked, waiting(pick.getReceivedAt(), now));
    }

    private static List<Part> distinct(List<Part> parts) {
        Set<String> seen = new LinkedHashSet<>();
        List<Part> out = new ArrayList<>();
        for (Part p : parts) if (seen.add(p.text())) out.add(p);
        return out;
    }
}
