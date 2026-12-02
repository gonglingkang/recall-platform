package com.recall.service.oa.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.LoadState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OA 待开会议抓取客户端。
 * <p>
 * 会议在 OA 门户「待办工作」里，是 {@code li.rowDiv[type='6']} 的条目（用户不点回执，所以一直在待办里）。
 * 门户列表里只有主题/发起人/相对时间（如「明日09:00」）和待办到达日期，真正的起止时间、地点、
 * 与会人都在会议详情页（{@code /meeting.do?method=view&meetingId=...}）——该地址就在标题的 onclick 里，
 * 直接按地址打开详情，不依赖点击行为。
 * <p>
 * 所有字段解析都容错：详情打不开或时间解析不了的会议直接跳过，不写兜底数据（宁可少写也不写错）。
 *
 * @author recall
 */
@Slf4j
@Component
public class OaMeetingClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 会议时间：`12-03 09:00 - 10:00`，详情页带年份时为 `2026-12-03 09:00 - 10:00` */
    private static final Pattern TIME_RANGE = Pattern.compile(
            "(?:(\\d{4})-)?(\\d{1,2})-(\\d{1,2})\\s+(\\d{1,2}):(\\d{2})\\s*[-–—~至]\\s*(\\d{1,2}):(\\d{2})");

    /** 详情页也常用相对说法：`明天 09:00 - 10:00` */
    private static final Pattern RELATIVE_RANGE = Pattern.compile(
            "(今天|明天|后天|大后天)\\s*(?:上午|下午|晚上)?\\s*(\\d{1,2}):(\\d{2})\\s*[-–—~至]\\s*(\\d{1,2}):(\\d{2})");

    /** 地点后面的时间后缀，如「24-404小会议（应急指挥办公室）(明天 09:00 - 10:00)」 */
    private static final Pattern TRAILING_TIME = Pattern.compile(
            "\\s*[（(]\\s*(?:\\d{1,4}-\\d{1,2}-\\d{1,2}|\\d{1,2}-\\d{1,2}|今天|明天|后天|大后天)[^）)]*[）)]\\s*$");

    /** 正文里的外部文档链接 */
    private static final Pattern DOC_URL = Pattern.compile("https?://doc\\.weixin\\.qq\\.com/\\S+");

    /** 正文里的会议地点（标签取值不稳时兜底），如「会议地点:\n24-404小会议」 */
    private static final Pattern LOCATION_IN_BODY = Pattern.compile("会议地点[：:]?\\s*\\n?\\s*([^\\n]{2,120})");

    /** 详情页地址里的会议 ID */
    private static final Pattern MEETING_ID = Pattern.compile("meetingId=(-?\\d+)");

    /** 每条会议详情新开一页，调试现场只在本次抓取的第一场会议留一份 */
    private boolean detailDumped;

    /**
     * 一条会议（详情页解析结果）。
     *
     * @param oaKey     OA 侧唯一标识（会议 ID）
     * @param title     会议主题
     * @param startTime 开始时间
     * @param endTime   结束时间
     * @param location  会议地点
     * @param organizer 发起人
     * @param host      主持人
     * @param recorder  记录人
     * @param attendees 与会人员（换行分隔）
     * @param category  会议分类
     * @param content   会议正文摘要
     * @param docUrl    正文中的外部文档链接
     * @param oaUrl     OA 详情页链接
     */
    public record MeetingRow(String oaKey, String title, LocalDateTime startTime, LocalDateTime endTime,
                             String location, String organizer, String host, String recorder,
                             String attendees, String category, String content, String docUrl, String oaUrl) {
    }

    /**
     * 一次抓取的结果。
     *
     * @param meetings   成功读到详情的会议
     * @param candidates 门户待办里识别到的会议条目数（含详情读不到/已取消的）
     */
    public record FetchResult(List<MeetingRow> meetings, int candidates) {
    }

    /**
     * 抓取门户待办里的全部会议。
     *
     * @param baseUrl  OA 根地址
     * @param username 账号
     * @param password 明文密码
     * @param headless 是否无头
     * @return 抓取结果（详情读不到、已取消的会议不在 meetings 里，但计入 candidates）
     */
    public FetchResult fetchMeetings(String baseUrl, String username, String password, boolean headless) {
        detailDumped = false;
        List<MeetingRow> result = new ArrayList<>();
        int candidates = 0;
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                    .setHeadless(headless)
                    .setArgs(List.of("--no-sandbox", "--disable-dev-shm-usage")));
            try {
                BrowserContext context = browser.newContext(new Browser.NewContextOptions().setLocale("zh-CN"));
                Page page = context.newPage();
                page.setDefaultTimeout(30_000);
                context.setDefaultTimeout(30_000);
                context.onDialog(dialog -> {
                    if ("beforeunload".equals(dialog.type())) {
                        dialog.accept();
                    } else {
                        log.warn("OA 页面出现未预期弹窗({})，已自动关闭: {}", dialog.type(), dialog.message());
                        dialog.dismiss();
                    }
                });

                OaBrowserSupport.login(page, baseUrl, username, password);
                candidates = collectMeetings(page, baseUrl, result);
            } finally {
                browser.close();
            }
        }
        return new FetchResult(result, candidates);
    }

    /** 在门户待办列表里逐条找会议，按详情地址打开读取；读不到的跳过。返回识别到的会议条目数 */
    private int collectMeetings(Page page, String baseUrl, List<MeetingRow> result) {
        // 等待门户内容懒加载
        page.waitForTimeout(3_000);
        Locator rows = page.locator("li.rowDiv[type='6']");
        int count = rows.count();
        log.info("OA 待办中会议条目数: {}", count);
        for (int i = 0; i < count; i++) {
            RowInfo info;
            try {
                info = readRow(rows.nth(i));
            } catch (Exception e) {
                continue; // 元素可能刚被重渲染
            }
            if (info == null) {
                continue;
            }
            log.info("OA 待办中发现会议: title={}, sender={}, url={}", info.title(), info.sender(), info.url());
            try {
                MeetingRow detail = openAndReadDetail(page, baseUrl, info);
                if (detail != null) {
                    result.add(detail);
                } else {
                    log.warn("OA 会议详情未读取到或已取消，跳过该会议: title={}", info.title());
                }
            } catch (Exception e) {
                log.warn("OA 会议详情读取失败，跳过该会议: title={}, err={}", info.title(), e.getMessage());
            }
        }
        return count;
    }

    /** 待办行信息（门户列表里能看到的） */
    private record RowInfo(String title, String sender, String url, String key) {
    }

    /** 读取一条会议待办：标题、发起人、详情地址（来自标题 onclick 里的 _openDataLink url） */
    private RowInfo readRow(Locator row) throws Exception {
        String raw = (String) row.evaluate(ROW_JS);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        JsonNode node = JSON.readTree(raw);
        String title = node.path("title").asText("").trim();
        String url = node.path("url").asText("").replace("&amp;", "&").trim();
        if (title.isEmpty() || url.isEmpty()) {
            return null;
        }
        Matcher idm = MEETING_ID.matcher(url);
        String key = idm.find() ? idm.group(1) : title + "@" + url;
        return new RowInfo(title, node.path("sender").asText("").trim(), url, key);
    }

    /** 按详情地址打开会议页，读取字段，读完关闭；读不到返回 null */
    private MeetingRow openAndReadDetail(Page page, String baseUrl, RowInfo info) throws Exception {
        String url = info.url().startsWith("http") ? info.url() : baseUrl + info.url();
        Page detail = page.context().newPage();
        try {
            detail.navigate(url);
            detail.waitForLoadState(LoadState.DOMCONTENTLOADED);
            detail.waitForTimeout(2_000);
            // 会议内容在 iframe 里（mainbodyFrame），顶层 body 基本是空的，要找到真正装内容的 frame
            Frame content = findContentFrame(detail);
            if (content == null) {
                dumpHtml(detail, "detail-no-frame");
                log.warn("OA 会议详情内容 frame 未找到: title={}", info.title());
                return null;
            }
            if (!detailDumped) {
                // 首次读详情时留一份现场，便于核对字段解析
                dumpFrame(content, "detail");
                detailDumped = true;
            }
            String raw = (String) content.evaluate(DETAIL_JS);
            JsonNode node = JSON.readTree(raw);
            String body = node.path("body").asText("");
            if (body.contains("已取消")) {
                // 会议在 OA 里已取消：不写入正常会议，交由同步服务按「消失」规则标记为已取消
                log.info("OA 会议已取消，跳过: title={}", info.title());
                return null;
            }
            String timeText = node.path("timeText").asText("");
            LocalDateTime[] range = resolveRange(timeText, body);
            if (range == null) {
                dumpHtml(detail, "detail-no-time");
                log.warn("OA 会议时间解析失败: title={}, timeText={}", info.title(), timeText);
                return null;
            }
            String docUrl = null;
            Matcher dm = DOC_URL.matcher(body);
            if (dm.find()) {
                docUrl = dm.group();
            }
            String title = node.path("title").asText("");
            String organizer = node.path("organizer").asText("");
            String location = stripTimeSuffix(node.path("location").asText(""));
            if (location.isBlank()) {
                Matcher lm = LOCATION_IN_BODY.matcher(body);
                if (lm.find()) {
                    location = stripTimeSuffix(lm.group(1).trim());
                }
            }
            // 只保留发起人：主持人/记录人不再从详情页取（用户不需要）
            return new MeetingRow(info.key(), cap(title.isBlank() ? info.title() : title, 300),
                    range[0], range[1],
                    cap(location, 300),
                    person(organizer.isBlank() ? info.sender() : organizer),
                    null, null,
                    node.path("attendees").asText(""),
                    person(node.path("category").asText("")),
                    truncate(body, 2000), docUrl, url);
        } finally {
            try {
                detail.close();
            } catch (Exception ignored) {
                // 页面可能已被 OA 自动关闭
            }
        }
    }

    /**
     * 找装会议内容的 frame：详情页正文在 mainbodyFrame 里，按「含会议时间/主持人」文本判定，
     * 顶层 body 命中就用顶层（结构可能因 OA 版本而异）。
     */
    private static Frame findContentFrame(Page detail) {
        List<Frame> frames = new ArrayList<>();
        frames.add(detail.mainFrame());
        frames.addAll(detail.frames());
        for (Frame f : frames) {
            try {
                Object text = f.evaluate("() => document.body ? document.body.innerText : ''");
                String t = text == null ? "" : text.toString();
                if (t.contains("会议时间") || (t.contains("会议地点") && t.contains("主持人"))) {
                    return f;
                }
            } catch (Exception ignored) {
                // frame 可能已销毁或跨域，跳过
            }
        }
        return null;
    }

    /**
     * 解析会议起止时间。详情页可能写 `12-03 09:00 - 10:00`、`2026-12-03 09:00 - 10:00`
     * 或 `明天 09:00 - 10:00`（用户看到的就是这种相对说法）。
     *
     * @return [start, end]；解析不到返回 null
     */
    private static LocalDateTime[] resolveRange(String timeText, String body) {
        LocalDateTime[] range = matchAbsolute(timeText);
        if (range == null) {
            range = matchRelative(timeText);
        }
        if (range == null) {
            // 标签取值不稳时，退化为在正文里找时间段
            range = matchAbsolute(body);
        }
        if (range == null) {
            range = matchRelative(body);
        }
        return range;
    }

    private static LocalDateTime[] matchAbsolute(String text) {
        Matcher tm = TIME_RANGE.matcher(text == null ? "" : text);
        if (!tm.find()) {
            return null;
        }
        int month = Integer.parseInt(tm.group(2));
        int day = Integer.parseInt(tm.group(3));
        LocalDate date = tm.group(1) != null
                ? LocalDate.of(Integer.parseInt(tm.group(1)), month, day)
                : nearestYear(month, day);
        return date == null ? null : buildRange(date,
                Integer.parseInt(tm.group(4)), Integer.parseInt(tm.group(5)),
                Integer.parseInt(tm.group(6)), Integer.parseInt(tm.group(7)));
    }

    private static LocalDateTime[] matchRelative(String text) {
        Matcher tm = RELATIVE_RANGE.matcher(text == null ? "" : text);
        if (!tm.find()) {
            return null;
        }
        LocalDate date = LocalDate.now().plusDays(switch (tm.group(1)) {
            case "明天" -> 1;
            case "后天" -> 2;
            case "大后天" -> 3;
            default -> 0;
        });
        return buildRange(date,
                Integer.parseInt(tm.group(2)), Integer.parseInt(tm.group(3)),
                Integer.parseInt(tm.group(4)), Integer.parseInt(tm.group(5)));
    }

    private static LocalDateTime[] buildRange(LocalDate date, int startHour, int startMinute,
                                              int endHour, int endMinute) {
        LocalDateTime start = LocalDateTime.of(date, LocalTime.of(startHour, startMinute));
        LocalDateTime end = LocalDateTime.of(date, LocalTime.of(endHour, endMinute));
        if (end.isBefore(start)) {
            end = end.plusDays(1);
        }
        return new LocalDateTime[]{start, end};
    }

    /** 不带年份时取离今天最近的那一年（跨年会议不会跑偏） */
    private static LocalDate nearestYear(int month, int day) {
        LocalDate today = LocalDate.now();
        LocalDate best = null;
        for (int year = today.getYear() - 1; year <= today.getYear() + 1; year++) {
            LocalDate candidate;
            try {
                candidate = LocalDate.of(year, month, day);
            } catch (Exception e) {
                continue;
            }
            if (best == null || Math.abs(ChronoUnit.DAYS.between(today, candidate))
                    < Math.abs(ChronoUnit.DAYS.between(today, best))) {
                best = candidate;
            }
        }
        return best;
    }

    /** 失败现场（HTML + 截图）写到临时目录，便于核对页面结构 */
    private void dumpHtml(Page page, String tag) {
        try {
            String base = System.getProperty("java.io.tmpdir") + "/oa-meeting-" + tag + "-" + System.currentTimeMillis();
            Files.writeString(Path.of(base + ".html"), page.content());
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of(base + ".png")).setFullPage(true));
            log.info("OA 会议调试快照: {}.html / .png", base);
        } catch (Exception e) {
            log.warn("OA 会议调试快照失败: {}", e.getMessage());
        }
    }

    /** frame 的调试现场（顶层 HTML 不包含 iframe 里的内容） */
    private void dumpFrame(Frame frame, String tag) {
        try {
            String base = System.getProperty("java.io.tmpdir") + "/oa-meeting-" + tag + "-frame-"
                    + System.currentTimeMillis();
            Files.writeString(Path.of(base + ".html"), frame.content());
            log.info("OA 会议调试快照(frame): {}.html", base);
        } catch (Exception e) {
            log.warn("OA 会议调试快照(frame)失败: {}", e.getMessage());
        }
    }

    // ===================== 页面解析 =====================

    /** 门户待办一行：标题在 .title，发起人在 .replyCard，详情地址在标题 span 的 onclick 里 */
    private static final String ROW_JS = """
            (row) => {
              const titleEl = row.querySelector('.title') || row.querySelector('.second');
              const title = titleEl
                ? (titleEl.getAttribute('title') || titleEl.textContent || '').trim()
                : '';
              const senderEl = row.querySelector('.replyCard');
              const sender = senderEl ? (senderEl.textContent || '').trim() : '';
              const second = row.querySelector('span.second');
              const onclick = second ? (second.getAttribute('onclick') || '') : '';
              const m = onclick.match(/'url':'([^']+)'/);
              const url = m ? m[1] : '';
              return JSON.stringify({ title, sender, url });
            }
            """;

    /** 详情页字段解析（按文案标签取值，不依赖具体 class） */
    private static final String DETAIL_JS = """
            () => {
              const body = document.body.innerText || '';
              const lines = body.split('\\n').map(s => s.trim()).filter(Boolean);
              const norm = (s) => (s || '').replace(/[：:]\\s*$/, '').trim();
              const compact = (s) => norm(s).replace(/\\s+/g, '');
              // 只保留第一行、且过长的内容视为串了相邻字段直接丢弃，避免把整段文字当成一个字段
              const oneLine = (s) => {
                const v = (s || '').split('\\n')[0].trim();
                return v.length > 120 ? '' : v;
              };
              const valAfterLabel = (label) => {
                const cands = [];
                for (const e of document.querySelectorAll('div,span,td,label,th')) {
                  const t = (e.textContent || '').trim();
                  if (compact(t) === label) {
                    const s = e.nextElementSibling;
                    if (s) {
                      const v = oneLine((s.textContent || '').trim());
                      if (v) cands.push(v);
                    }
                    const p = e.parentElement;
                    if (p) {
                      const v = oneLine((p.innerText || '').replace(t, '').trim());
                      if (v) cands.push(v);
                    }
                  } else if (compact(t).startsWith(label) && compact(t).length > label.length) {
                    // 标签和值在同一行（如「会议时间  12-03 09:00 - 10:00」）
                    const v = oneLine(norm(t).slice(norm(t).indexOf(label) + label.length).trim());
                    if (v) cands.push(v);
                  }
                }
                const i = lines.findIndex(t => compact(t) === label);
                if (i >= 0 && i + 1 < lines.length) {
                  const v = oneLine(lines[i + 1]);
                  if (v) cands.push(v);
                }
                // 同一字段在页面上可能有多份副本（打印模板里是整段文字）：取最短的合法值
                cands.sort((a, b) => a.length - b.length);
                return cands.find(v => v.length <= 80) || '';
              };
              const attendees = [];
              const ai = lines.findIndex(t => compact(t).startsWith('与会人员') || compact(t).startsWith('与会员'));
              if (ai >= 0) {
                for (let j = ai + 1; j < lines.length && attendees.length < 50; j++) {
                  const t = lines[j];
                  const c = compact(t);
                  if (/^(参加|不参加|未回执|待定|主持人|记录人|告知人|会议分类|催办|签到)/.test(c)) break;
                  if (c === '邀请' || c === '显示全部' || c === '参会人员' || c === '与会人员' || c === '与会员') continue;
                  attendees.push(t);
                }
              }
              let title = '';
              for (const sel of ['.subject', '[class*="subject"]', 'h1', 'h2']) {
                const e = document.querySelector(sel);
                if (e && (e.textContent || '').trim()) { title = (e.textContent || '').trim(); break; }
              }
              if (!title && lines.length) title = lines[0];
              return JSON.stringify({
                title,
                timeText: valAfterLabel('会议时间'),
                location: valAfterLabel('会议地点'),
                organizer: valAfterLabel('发起人'),
                category: valAfterLabel('会议分类'),
                attendees: attendees.join('\\n'),
                body
              });
            }
            """;

    private static String stripOrganizerSuffix(String s) {
        return s == null ? "" : s.replaceAll("\\s*[（(]\\d{4}-\\d{2}-\\d{2}[^）)]*[）)]\\s*$", "").trim();
    }

    private static String stripTimeSuffix(String s) {
        return s == null ? "" : TRAILING_TIME.matcher(s).replaceFirst("").trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 人名/分类类字段：只取第一行并去掉发起时间后缀，防止把相邻字段的文字一起带进来 */
    private static String person(String s) {
        return cap(stripOrganizerSuffix(firstLine(s)), 100);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int i = s.indexOf('\n');
        return (i >= 0 ? s.substring(0, i) : s).trim();
    }

    /** 按列宽兜底截断（详情页标签取值不稳时可能带出整段文字） */
    private static String cap(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
