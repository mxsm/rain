(() => {
    "use strict";

    const byId = id => document.getElementById(id);
    const countFormat = new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 0 });
    const compactFormat = new Intl.NumberFormat("zh-CN", { notation: "compact", maximumFractionDigits: 1 });
    const decimalFormat = new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 2 });
    const clock = new Intl.DateTimeFormat("zh-CN", {
        hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23"
    });
    const dialog = byId("settings-dialog");
    const interval = byId("interval");
    const overview = byId("overview-view");
    const samples = [];
    let rangeMinutes = 1;
    let token = "";
    let last = null;
    let baseline = null;
    let request = null;
    let nextPoll;
    let needsToken = false;

    function showText(id, value) {
        byId(id).textContent = value;
    }

    function showNumber(id, value, formatter = countFormat) {
        const element = byId(id);
        element.textContent = value == null ? "—" : (value >= 100000 ? compactFormat : formatter).format(value);
        element.title = value == null ? "" : formatter.format(value);
    }

    function duration(seconds) {
        if (seconds < 60) return seconds + " 秒";
        const minutes = Math.floor(seconds / 60);
        const hours = Math.floor(minutes / 60);
        if (hours >= 24) return Math.floor(hours / 24) + " 天 " + hours % 24 + " 小时";
        if (hours) return hours + " 小时 " + minutes % 60 + " 分";
        return minutes + " 分 " + seconds % 60 + " 秒";
    }

    function status(label, tone = "") {
        const badge = byId("status");
        if (badge.lastElementChild.textContent !== label) badge.lastElementChild.textContent = label;
        badge.dataset.tone = tone;
        byId("footer-dot").style.color = tone === "live" ? "var(--live)" : "var(--quiet)";
    }

    function notice(message = "", authenticate = false) {
        byId("notice").hidden = !message;
        showText("notice-message", message);
        byId("notice-settings").hidden = !authenticate;
    }

    function composition(segment, snowflake) {
        const total = segment + snowflake;
        const share = total ? segment * 100 / total : null;
        const remaining = total ? 100 - share : null;
        const percent = value => value == null ? "—" : Number(value.toFixed(1)) + "%";
        showText("mix-percent", percent(share));
        showText("share-segment", percent(share));
        showText("share-snowflake", percent(remaining));
        showNumber("mix-segment", segment);
        showNumber("mix-snowflake", snowflake);
        const gap = share && remaining ? Math.min(0.9, share / 3, remaining / 3) : 0;
        const segmentLength = (share ?? 0) - gap;
        const snowflakeLength = (remaining ?? 0) - gap;
        byId("ring-segment").style.strokeDasharray = segmentLength + " " + (100 - segmentLength);
        byId("ring-snowflake").style.strokeDasharray = snowflakeLength + " " + (100 - snowflakeLength);
        byId("ring-snowflake").style.strokeDashoffset = -(share ?? 0);
        byId("donut").setAttribute("aria-label", total ? "号段 " + percent(share) + "，Snowflake " + percent(remaining) : "当前实例尚未发号");
    }

    function renderSnapshot(snapshot) {
        const { segment, snowflake, timestamp } = snapshot;
        const instanceChanged = last && snapshot.instanceId !== last.instanceId;
        // A restarted process or a backward server clock starts its own timeline.
        if (instanceChanged || (last && timestamp < last.timestamp)) {
            samples.length = 0;
            baseline = null;
        }
        const point = { timestamp, segment: null, snowflake: null };
        if (baseline && timestamp > baseline.timestamp) {
            const seconds = (timestamp - baseline.timestamp) / 1000;
            const segmentDelta = segment.generated - baseline.segment.generated;
            const snowflakeDelta = snowflake.generated - baseline.snowflake.generated;
            const pollSeconds = Number(interval.value);
            if (segmentDelta >= 0 && snowflakeDelta >= 0 && (!pollSeconds || seconds <= Math.max(15, pollSeconds * 3))) {
                point.segment = segmentDelta / seconds;
                point.snowflake = snowflakeDelta / seconds;
            }
        }
        if (samples.at(-1)?.timestamp !== timestamp) samples.push(point);
        while (samples.length && samples[0].timestamp < timestamp - 15 * 60000) samples.shift();
        baseline = snapshot;
        last = snapshot;
        showText("instance", snapshot.instanceId.slice(0, 8));
        byId("instance").title = snapshot.instanceId;
        showText("uptime", duration(snapshot.uptimeSeconds));
        showNumber("total", segment.generated + snowflake.generated);
        showNumber("rate", point.segment == null ? null : point.segment + point.snowflake, decimalFormat);
        const averageLatency = segment.allocationCount ? segment.allocationTotalMillis / segment.allocationCount : null;
        showNumber("latency", averageLatency, decimalFormat);
        showNumber("errors", segment.allocationFailures + snowflake.clockRollbacks);
        showNumber("segment-count", segment.generated);
        showNumber("segment-rate", point.segment, decimalFormat);
        showNumber("allocations", segment.allocationCount);
        showNumber("snow-count", snowflake.generated);
        showNumber("snowflake-rate", point.snowflake, decimalFormat);
        showText("worker", snowflake.workerId < 0 ? "未分配" : snowflake.workerId);
        const capacity = countFormat.format(segment.cache.capacity);
        showText("cache", countFormat.format(segment.cache.panels) + " / " + capacity);
        showText("cache-aliases", countFormat.format(segment.cache.aliases) + " / " + capacity);
        showNumber("panel-evictions", segment.cache.panelEvictions);
        showNumber("alias-evictions", segment.cache.aliasEvictions);
        showNumber("cache-discards", segment.cache.discardedSegments);
        showNumber("allocation-latency", averageLatency, decimalFormat);
        showNumber("allocation-total-ms", segment.allocationTotalMillis, decimalFormat);
        showNumber("failures", segment.allocationFailures);
        showNumber("prefetch-discards", segment.discarded);
        showNumber("rollbacks", snowflake.clockRollbacks);
        for (const id of ["errors", "failures", "rollbacks"]) {
            byId(id).classList.toggle("has-errors", byId(id).textContent !== "0");
        }
        composition(segment.generated, snowflake.generated);
        showText("updated", clock.format(timestamp));
        byId("updated").dateTime = new Date(timestamp).toISOString();
        if (!overview.hidden) window.RainTrend.draw(samples, rangeMinutes);
        status(Number(interval.value) ? "实时采样" : "已暂停", Number(interval.value) ? "live" : "");
        notice(instanceChanged ? "已切换服务实例，趋势从当前实例重新采样。" : "");
    }

    function schedule() {
        clearTimeout(nextPoll);
        if (!document.hidden && !needsToken && Number(interval.value)) {
            nextPoll = setTimeout(refresh, Number(interval.value) * 1000);
        }
    }

    async function refresh() {
        clearTimeout(nextPoll);
        request?.abort();
        const controller = new AbortController();
        request = controller;
        const timeout = setTimeout(() => controller.abort(), 10000);
        byId("refresh").disabled = true;
        try {
            const response = await fetch("../api/v1/monitor", {
                headers: token ? { Authorization: "Bearer " + token } : {},
                cache: "no-store", mode: "same-origin", redirect: "error", signal: controller.signal
            });
            if (request !== controller) return;
            needsToken = response.status === 401 || response.status === 403;
            if (needsToken) {
                baseline = null;
                status("需要认证", "warning");
                const message = token ? "令牌未通过认证，请更新访问令牌。" : "该实例已启用认证，请输入访问令牌以读取监控数据。";
                notice(message + (last ? " 当前显示上次采样。" : ""), true);
                return;
            }
            if (!response.ok) throw new Error("Monitor request failed");
            const payload = await response.json();
            if (request !== controller) return;
            if (payload.code !== "SUCCESS" || !payload.data) throw new Error("Invalid monitor response");
            renderSnapshot(payload.data);
        } catch {
            if (request !== controller) return;
            baseline = null;
            status("连接中断", "warning");
            notice(last ? "采样中断，当前显示最近一次成功采样的数据。" : "暂时无法读取监控数据，请检查服务连接后刷新。");
        } finally {
            clearTimeout(timeout);
            if (request === controller) {
                request = null;
                byId("refresh").disabled = false;
                schedule();
            }
        }
    }

    function openSettings() {
        byId("token").value = token;
        dialog.showModal();
        byId("token").focus();
    }

    byId("refresh").addEventListener("click", refresh);
    byId("open-settings").addEventListener("click", openSettings);
    byId("notice-settings").addEventListener("click", openSettings);
    for (const id of ["cancel-settings", "close-settings"]) {
        byId(id).addEventListener("click", () => dialog.close());
    }
    dialog.addEventListener("close", () => { byId("token").value = ""; });
    byId("settings-form").addEventListener("submit", event => {
        event.preventDefault();
        token = byId("token").value.trim();
        dialog.close();
        needsToken = false;
        refresh();
    });
    interval.addEventListener("change", () => {
        baseline = null;
        if (Number(interval.value)) {
            refresh();
        } else {
            clearTimeout(nextPoll);
            if (!needsToken) status("已暂停");
        }
    });
    document.addEventListener("visibilitychange", () => {
        clearTimeout(nextPoll);
        baseline = null;
        if (!document.hidden && Number(interval.value) && !needsToken) refresh();
    });
    for (const button of document.querySelectorAll("[data-range]")) {
        button.addEventListener("click", () => {
            rangeMinutes = Number(button.dataset.range);
            for (const item of document.querySelectorAll("[data-range]")) {
                item.setAttribute("aria-pressed", String(item === button));
            }
            window.RainTrend.draw(samples, rangeMinutes);
        });
    }
    function showView(focusHeading = false) {
        const details = location.hash === "#generators";
        overview.hidden = details;
        byId("generators-view").hidden = !details;
        const title = byId("title");
        title.textContent = details ? "生成器详情" : "生成器监控";
        document.title = title.textContent + " · Rain";
        for (const link of document.querySelectorAll("nav a")) {
            if (link.hash === (details ? "#generators" : "#overview")) link.setAttribute("aria-current", "page");
            else link.removeAttribute("aria-current");
        }
        if (focusHeading) {
            title.focus({ preventScroll: true });
            window.scrollTo(0, 0);
        }
        if (!details) window.RainTrend.draw(samples, rangeMinutes);
    }
    document.querySelector(".skip-link").addEventListener("click", event => {
        event.preventDefault();
        byId("title").focus();
    });
    window.addEventListener("hashchange", () => showView(true));
    showView();
    refresh();
})();
