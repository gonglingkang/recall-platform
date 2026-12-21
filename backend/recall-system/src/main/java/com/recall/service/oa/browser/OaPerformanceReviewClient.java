package com.recall.service.oa.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.LoadState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * OA「绩效面谈表」探测客户端。
 * <p>
 * 绩效面谈由行政统一发起，出现在门户待办的协同里（标题形如「绩效面谈表-姓名-2026-11-19」）。
 * 当前只做探测：打开表单、抓取字段标签与页面快照，供确定自动填写映射；字段确认后再实现填写。
 *
 * @author recall
 */
@Slf4j
@Component
public class OaPerformanceReviewClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 表单字段（textarea）与推断出的标签。
     *
     * @param index     textarea 顺序
     * @param label     从祖先节点文本推断的字段标签（截断）
     * @param placeholder 输入框占位提示
     */
    public record FieldInfo(int index, String label, String placeholder) {
    }

    /**
     * 探测结果。
     *
     * @param found        是否在门户待办里找到绩效面谈
     * @param title        待办标题
     * @param textareaCount 表单里 textarea 数量
     * @param fields       字段列表
     * @param dumpPath     页面快照路径（HTML）
     * @param preview      表单文本前 1500 字（用于人工核对字段）
     * @param error        失败原因
     */
    public record DiscoverResult(boolean found, String title, int textareaCount,
                                 List<FieldInfo> fields, String dumpPath, String preview, String error) {
    }

    /**
     * 面谈四段内容（自动填写用）。
     */
    public record Sections(String highlights, String shortcomings, String deviation, String nextFocus) {
    }

    /**
     * 自动填写结果。
     *
     * @param found   是否找到绩效面谈待办
     * @param skipped 是否因已填写过而跳过
     * @param title   待办标题
     * @param period  考核期 YYYY-MM（取自表单）
     * @param filled  是否已成功暂存
     * @param error   失败原因
     */
    public record FillResult(boolean found, boolean skipped, String title, String period,
                             boolean filled, String error) {
    }

    /**
     * 找到绩效面谈并自动填写四段内容，最后只点「暂存待办」，不提交。
     *
     * @param contentProvider 根据考核期生成四段内容；返回 null 表示生成失败
     * @param alreadyFilled   已填写过的标题判断（命中则跳过，不重复填写/通知）
     */
    public FillResult fill(String baseUrl, String username, String password, boolean headless,
                           java.util.function.Function<String, Sections> contentProvider,
                           java.util.function.Predicate<String> alreadyFilled) {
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
                page.waitForTimeout(3_000);

                Locator candidates = page.locator("text=绩效面谈");
                int count = candidates.count();
                for (int i = 0; i < count; i++) {
                    Locator candidate = candidates.nth(i);
                    String rowText;
                    try {
                        if (!candidate.isVisible()) {
                            continue;
                        }
                        rowText = (String) candidate.evaluate(ROW_JS);
                    } catch (Exception e) {
                        continue;
                    }
                    if (rowText == null || rowText.isBlank()) {
                        continue;
                    }
                    String title = pickTitle(rowText);
                    if (alreadyFilled != null && alreadyFilled.test(title)) {
                        log.info("绩效面谈已填写过，跳过: title={}", title);
                        return new FillResult(true, true, title, null, true, null);
                    }
                    return openAndFill(page, context, candidate, title, contentProvider);
                }
                return new FillResult(false, false, null, null, false, "门户待办里没有找到「绩效面谈」");
            } finally {
                browser.close();
            }
        } catch (Exception e) {
            log.warn("绩效面谈自动填写失败: {}", e.getMessage());
            return new FillResult(false, false, null, null, false, e.getMessage());
        }
    }

    /** 打开表单 → 读考核期 → 生成内容 → 填写 → 暂存 */
    private FillResult openAndFill(Page page, BrowserContext context, Locator candidate, String title,
                                   java.util.function.Function<String, Sections> contentProvider) throws Exception {
        String beforeUrl = page.url();
        Page detail = null;
        boolean sameTab = false;
        try {
            ElementHandle target = candidate.evaluateHandle(CLICK_TARGET_JS).asElement();
            detail = context.waitForPage(new BrowserContext.WaitForPageOptions().setTimeout(20_000),
                    () -> target.click());
        } catch (Exception e) {
            if (!page.url().equals(beforeUrl)) {
                detail = page;
                sameTab = true;
            } else {
                return new FillResult(true, false, title, null, false,
                        "详情页没打开（既没弹新窗口也没跳转）: " + e.getMessage());
            }
        }
        try {
            detail.waitForLoadState(LoadState.DOMCONTENTLOADED);
            detail.waitForTimeout(2_000);
            Frame form = waitForFormFrame(detail);
            if (form == null) {
                dump(detail, "no-form");
                return new FillResult(true, false, title, null, false, "表单 iframe 未找到（已保存快照）");
            }
            detail.waitForTimeout(1_500);
            String period = (String) form.evaluate(PERIOD_JS);
            if (period == null || period.isBlank()) {
                dump(form, "no-period");
                return new FillResult(true, false, title, null, false, "未读到表单里的「考核期」（已保存快照）");
            }
            Sections sections = contentProvider.apply(period);
            if (sections == null) {
                return new FillResult(true, false, title, period, false, "绩效面谈内容生成失败");
            }
            String fillRaw = (String) form.evaluate(FILL_JS, List.of(
                    sections.highlights(), sections.shortcomings(),
                    sections.deviation(), sections.nextFocus()));
            JsonNode node = JSON.readTree(fillRaw);
            if (!node.path("ok").asBoolean(false)) {
                dump(form, "fill-failed");
                return new FillResult(true, false, title, period, false,
                        "填写失败: " + node.path("error").asText("") + "（已保存快照）");
            }
            // 只暂存，绝不点提交
            detail.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                    new Page.GetByRoleOptions().setName("暂存待办")).click();
            try {
                detail.waitForURL("**/showDealSuccessfully**", new Page.WaitForURLOptions().setTimeout(60_000));
            } catch (Exception e) {
                if (detail.isClosed()) {
                    log.info("暂存后 OA 自动关闭了协同窗口，视为暂存成功");
                } else {
                    dump(detail, "save-failed");
                    return new FillResult(true, false, title, period, false,
                            "暂存未完成: " + e.getMessage());
                }
            }
            log.info("绩效面谈已暂存: title={}, period={}", title, period);
            return new FillResult(true, false, title, period, true, null);
        } finally {
            if (detail != null && !sameTab) {
                try {
                    detail.close();
                } catch (Exception ignored) {
                    // OA 可能自动关闭窗口
                }
            }
        }
    }

    /**
     * 登录 OA 并打开绩效面谈表单做探测（不填写、不暂存）。
     */
    public DiscoverResult discover(String baseUrl, String username, String password, boolean headless) {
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
                page.waitForTimeout(3_000);

                Locator candidates = page.locator("text=绩效面谈");
                int count = candidates.count();
                log.info("OA 门户中「绩效面谈」候选数: {}", count);
                for (int i = 0; i < count; i++) {
                    Locator candidate = candidates.nth(i);
                    String rowText;
                    try {
                        if (!candidate.isVisible()) {
                            continue;
                        }
                        rowText = (String) candidate.evaluate(ROW_JS);
                    } catch (Exception e) {
                        continue;
                    }
                    if (rowText == null || rowText.isBlank()) {
                        continue;
                    }
                    String title = pickTitle(rowText);
                    log.info("发现绩效面谈待办: title={}, row={}", title, rowText.replace('\n', '|'));
                    return openAndInspect(page, context, baseUrl, candidate, title);
                }
                return new DiscoverResult(false, null, 0, List.of(), null, null,
                        "门户待办里没有找到「绩效面谈」");
            } finally {
                browser.close();
            }
        } catch (Exception e) {
            log.warn("绩效面谈探测失败: {}", e.getMessage());
            return new DiscoverResult(false, null, 0, List.of(), null, null, e.getMessage());
        }
    }

    /** 点开绩效面谈，等待表单 iframe 出现，抓取字段与快照 */
    private DiscoverResult openAndInspect(Page page, BrowserContext context, String baseUrl,
                                          Locator candidate, String title) throws Exception {
        String beforeUrl = page.url();
        Page detail = null;
        boolean sameTab = false;
        try {
            ElementHandle target = candidate.evaluateHandle(CLICK_TARGET_JS).asElement();
            detail = context.waitForPage(new BrowserContext.WaitForPageOptions().setTimeout(20_000),
                    () -> target.click());
        } catch (Exception e) {
            if (!page.url().equals(beforeUrl)) {
                detail = page;
                sameTab = true;
            } else {
                dump(page, "portal");
                return new DiscoverResult(false, title, 0, List.of(), null, null,
                        "详情页没打开（既没弹新窗口也没跳转）: " + e.getMessage());
            }
        }
        try {
            detail.waitForLoadState(LoadState.DOMCONTENTLOADED);
            detail.waitForTimeout(2_000);
            Frame form = waitForFormFrame(detail);
            if (form == null) {
                dump(detail, "no-form");
                return new DiscoverResult(false, title, 0, List.of(), null, null,
                        "表单 iframe 未找到（已保存快照）");
            }
            detail.waitForTimeout(1_500);
            String fieldsRaw = (String) form.evaluate(FIELDS_JS);
            JsonNode node = JSON.readTree(fieldsRaw);
            List<FieldInfo> fields = new ArrayList<>();
            node.path("fields").forEach(f -> fields.add(new FieldInfo(
                    f.path("index").asInt(), f.path("label").asText(""), f.path("placeholder").asText(""))));
            String preview = node.path("preview").asText("");
            String dumpPath = dump(form, "form");
            log.info("绩效面谈表单探测完成: textarea={}, dump={}", fields.size(), dumpPath);
            return new DiscoverResult(true, title, fields.size(), fields, dumpPath, preview, null);
        } finally {
            if (detail != null && !sameTab) {
                try {
                    detail.close();
                } catch (Exception ignored) {
                    // OA 可能自动关闭窗口
                }
            }
        }
    }

    /** 等 cap4 表单 iframe 里出现 textarea；OA 表单加载偶发很慢，最多等 90 秒并定期输出 frame 状态 */
    private Frame waitForFormFrame(Page detail) {
        for (int i = 0; i < 90; i++) {
            for (Frame frame : detail.frames()) {
                try {
                    if (!frame.url().contains("/cap4/")) {
                        continue;
                    }
                    Object n = frame.evaluate("() => document.querySelectorAll('textarea').length");
                    if (n instanceof Number && ((Number) n).intValue() > 0) {
                        if (i > 0) {
                            log.info("绩效面谈表单 iframe 已就绪: 等待 {} 秒", i);
                        }
                        return frame;
                    }
                } catch (Exception ignored) {
                    // frame 可能还在导航或已销毁
                }
            }
            if (i > 0 && i % 15 == 0) {
                StringBuilder sb = new StringBuilder();
                for (Frame frame : detail.frames()) {
                    sb.append("[").append(frame.url()).append("] ");
                }
                log.info("绩效面谈等待表单 iframe: 已等 {} 秒, frames={}", i, sb);
            }
            detail.waitForTimeout(1_000);
        }
        log.warn("绩效面谈表单 iframe 等待超过 90 秒仍未出现 textarea");
        return null;
    }

    /** 保存页面快照（HTML + 截图）到临时目录 */
    private String dump(Page page, String tag) {
        try {
            String base = System.getProperty("java.io.tmpdir") + "/oa-perf-" + tag + "-" + System.currentTimeMillis();
            Files.writeString(Path.of(base + ".html"), page.content());
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of(base + ".png")).setFullPage(true));
            log.info("绩效面谈探测快照: {}.html / .png", base);
            return base + ".html";
        } catch (Exception e) {
            log.warn("绩效面谈探测快照失败: {}", e.getMessage());
            return null;
        }
    }

    private String dump(Frame frame, String tag) {
        try {
            String base = System.getProperty("java.io.tmpdir") + "/oa-perf-" + tag + "-" + System.currentTimeMillis();
            Files.writeString(Path.of(base + ".html"), frame.content());
            log.info("绩效面谈表单快照: {}.html", base);
            return base + ".html";
        } catch (Exception e) {
            log.warn("绩效面谈表单快照失败: {}", e.getMessage());
            return null;
        }
    }

    /** 从「绩效面谈」候选往上找含日期的待办行，返回行文本 */
    private static final String ROW_JS = """
            (el) => {
              let p = el;
              for (let i = 0; i < 10 && p; i++, p = p.parentElement) {
                const t = (p.innerText || '').trim();
                if (/\\d{4}-\\d{2}-\\d{2}/.test(t)) return t;
              }
              return '';
            }
            """;

    /** 行的点击目标：优先标题链接，否则整行 */
    private static final String CLICK_TARGET_JS = """
            (el) => {
              let p = el;
              for (let i = 0; i < 10 && p; i++, p = p.parentElement) {
                if (/\\d{4}-\\d{2}-\\d{2}/.test(p.innerText || '')) {
                  return p.querySelector('a') || p;
                }
              }
              return el;
            }
            """;

    /** 从表单正文读取考核期：显示为「考核期 2026年10月」→ 返回 2026-10 */
    private static final String PERIOD_JS = """
            () => {
              const t = document.body.innerText || '';
              const m = t.match(/考核期[\\s\\S]{0,20}?(\\d{4})年(\\d{1,2})月/);
              return m ? (m[1] + '-' + String(m[2]).padStart(2, '0')) : '';
            }
            """;

    /**
     * 填写四段内容：按字段标签（亮点/不足/偏差/下期改进）匹配 textarea，
     * 匹配不到时按剩余输入框顺序兜底；返回实际写入的索引便于核对。
     */
    private static final String FILL_JS = """
            ([highlights, shortcomings, deviation, nextFocus]) => {
              const areas = [...document.querySelectorAll('textarea')];
              const labelOf = (ta) => {
                let p = ta;
                for (let i = 0; i < 8 && p; i++, p = p.parentElement) {
                  const t = (p.innerText || '').replace(/\\s+/g, '');
                  if (t.length > 0) return t;
                }
                return '';
              };
              const labels = areas.map(labelOf);
              const keys = [['亮点'], ['不足'], ['偏差'], ['下期', '改进']];
              const values = [highlights, shortcomings, deviation, nextFocus];
              const used = new Set();
              const map = [];
              const setValue = (el, v) => {
                const set = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set;
                set.call(el, v);
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              };
              for (let k = 0; k < keys.length; k++) {
                let idx = -1;
                for (let i = 0; i < areas.length; i++) {
                  if (used.has(i)) continue;
                  if (keys[k].some(kw => labels[i].includes(kw))) { idx = i; break; }
                }
                if (idx < 0) {
                  for (let i = 0; i < areas.length; i++) {
                    if (!used.has(i)) { idx = i; break; }
                  }
                }
                if (idx < 0) return JSON.stringify({ ok: false, error: '输入框数量不足', labels });
                used.add(idx);
                setValue(areas[idx], values[k]);
                map.push({ key: k, index: idx });
              }
              return JSON.stringify({ ok: true, map, labels });
            }
            """;

    /** 抓取表单 textarea 与推断标签、表单文本预览 */    private static final String FIELDS_JS = """
            () => {
              const labelOf = (ta) => {
                let p = ta;
                for (let i = 0; i < 6 && p; i++, p = p.parentElement) {
                  const t = (p.innerText || '').replace(/\\s+/g, ' ').trim();
                  if (t) return t.slice(0, 120);
                }
                return '';
              };
              const fields = [...document.querySelectorAll('textarea')].map((ta, i) => ({
                index: i,
                label: labelOf(ta),
                placeholder: ta.getAttribute('placeholder') || ''
              }));
              const body = document.body.innerText || '';
              return JSON.stringify({ fields, preview: body.slice(0, 1500) });
            }
            """;

    private static String pickTitle(String rowText) {
        for (String line : rowText.split("\\R")) {
            String t = line.trim();
            if (t.contains("绩效面谈")) {
                return t;
            }
        }
        return rowText.split("\\R")[0].trim();
    }
}
