(() => {
    "use strict";

    const clock = new Intl.DateTimeFormat("zh-CN", {
        hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23"
    });
    const rate = new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 2 });
    const tick = new Intl.NumberFormat("zh-CN", { notation: "compact", maximumFractionDigits: 2 });
    const series = ["segment", "snowflake"];
    const theme = getComputedStyle(document.documentElement);
    const chart = document.getElementById("trend-chart");
    const canvas = document.getElementById("trend-canvas");
    const tooltip = document.getElementById("trend-tooltip");
    const empty = document.getElementById("trend-empty");
    const ctx = canvas.getContext("2d");
    let visible = [];
    let selectedTime = null;
    let start = 0;
    let end = 0;
    let plot;

    function colorFor(name) {
        return theme.getPropertyValue("--" + name).trim();
    }

    function draw(samples, rangeMinutes) {
        const windowMs = rangeMinutes * 60_000;
        end = samples.at(-1)?.timestamp ?? Date.now();
        // Grow the time window as samples arrive, keeping the first few ticks legible.
        start = Math.max(end - windowMs, Math.min(samples[0]?.timestamp ?? end, end - 10_000));
        visible = samples.filter(sample => sample.timestamp >= start);
        if (!visible.some(sample => sample.timestamp === selectedTime)) selectedTime = null;
        const hasRate = visible.some(sample => series.some(key => Number.isFinite(sample[key])));
        empty.hidden = hasRate;
        if (!hasRate) {
            empty.textContent = samples.length ? "等待下一次采样以计算速率" : "等待首个采样";
        }
        paint();
    }

    function tickStep(maximum) {
        if (maximum === 0) return 0.25;
        const rough = maximum / 4;
        const scale = 10 ** Math.floor(Math.log10(rough));
        return [1, 2, 2.5, 5, 10].find(value => value * scale >= rough) * scale;
    }

    function xAt(time) {
        return plot.left + ((time - start) / (end - start)) * (plot.right - plot.left);
    }

    function yAt(value) {
        return plot.bottom - (value / plot.topValue) * (plot.bottom - plot.top);
    }

    function paint() {
        const { width, height } = canvas.getBoundingClientRect();
        if (width < 90 || height < 55) return;
        const dpr = window.devicePixelRatio || 1;
        const pixelWidth = Math.round(width * dpr);
        const pixelHeight = Math.round(height * dpr);
        if (canvas.width !== pixelWidth || canvas.height !== pixelHeight) {
            canvas.width = pixelWidth;
            canvas.height = pixelHeight;
        }
        ctx.setTransform(pixelWidth / width, 0, 0, pixelHeight / height, 0, 0);
        ctx.clearRect(0, 0, width, height);
        ctx.font = '11px ui-monospace, Consolas, "Microsoft YaHei", monospace';
        let peak = 0;
        for (const sample of visible) {
            for (const key of series) {
                if (Number.isFinite(sample[key])) peak = Math.max(peak, sample[key]);
            }
        }
        const step = tickStep(peak);
        plot = {
            left: Math.max(35, ctx.measureText(tick.format(step * 4)).width + 13),
            right: width - 4, top: 9, bottom: height - 27, topValue: step * 4
        };
        drawAxes(width, height, step);
        for (const key of series) drawSeries(key);
        drawSelection();
    }

    function drawAxes(width, height, step) {
        ctx.lineWidth = 1;
        ctx.fillStyle = colorFor("chart-ticks");
        ctx.strokeStyle = colorFor("chart-grid");
        ctx.textBaseline = "middle";
        ctx.textAlign = "right";
        for (let i = 0; i <= 4; i++) {
            const y = yAt(i * step);
            ctx.beginPath();
            ctx.moveTo(plot.left, y);
            ctx.lineTo(plot.right, y);
            ctx.stroke();
            ctx.fillText(tick.format(i * step), plot.left - 9, y);
        }
        if (!visible.length) return;
        const columns = Math.max(1, Math.min(5, Math.floor((plot.right - plot.left) / 88)));
        for (let i = 0; i <= columns; i++) {
            const time = start + (end - start) * i / columns;
            ctx.textAlign = "center";
            const label = clock.format(time);
            const halfWidth = ctx.measureText(label).width / 2;
            const x = Math.max(halfWidth, Math.min(xAt(time), width - halfWidth));
            ctx.fillText(label, x, height - 8);
        }
    }

    function drawSeries(key) {
        const color = colorFor(key);
        const gradient = ctx.createLinearGradient(0, plot.top, 0, plot.bottom);
        gradient.addColorStop(0, color);
        gradient.addColorStop(1, "rgba(0,0,0,0)");
        let run = [];
        function finishRun() {
            if (!run.length) return;
            const first = run[0];
            const last = run.at(-1);
            ctx.beginPath();
            ctx.moveTo(xAt(first.timestamp), yAt(first[key]));
            for (let i = 1; i < run.length; i++) {
                ctx.lineTo(xAt(run[i].timestamp), yAt(run[i][key]));
            }
            ctx.strokeStyle = color;
            ctx.lineWidth = 2;
            ctx.lineJoin = "round";
            ctx.setLineDash(key === "snowflake" ? [5, 3] : []);
            ctx.stroke();
            ctx.setLineDash([]);
            ctx.lineTo(xAt(last.timestamp), plot.bottom);
            ctx.lineTo(xAt(first.timestamp), plot.bottom);
            ctx.closePath();
            ctx.fillStyle = gradient;
            ctx.globalAlpha = key === "segment" ? 0.12 : 0.11;
            ctx.fill();
            ctx.globalAlpha = 1;
            if (run.length === 1 || last === visible.at(-1)) {
                dot(xAt(last.timestamp), yAt(last[key]), color);
            }
            run = [];
        }
        for (const sample of visible) {
            if (Number.isFinite(sample[key])) run.push(sample);
            else finishRun();
        }
        finishRun();
    }

    function dot(x, y, color) {
        ctx.beginPath();
        ctx.arc(x, y, 2.6, 0, Math.PI * 2);
        ctx.fillStyle = color;
        ctx.fill();
    }

    function drawSelection() {
        const sample = visible.find(item => item.timestamp === selectedTime);
        tooltip.hidden = !sample;
        if (!sample) return;
        const x = xAt(sample.timestamp);
        ctx.beginPath();
        ctx.setLineDash([3, 4]);
        ctx.lineWidth = 1;
        ctx.strokeStyle = colorFor("chart-guide");
        ctx.moveTo(x, plot.top);
        ctx.lineTo(x, plot.bottom);
        ctx.stroke();
        ctx.setLineDash([]);
        for (const key of series) {
            if (Number.isFinite(sample[key])) dot(x, yAt(sample[key]), colorFor(key));
        }
        const displayRate = value => Number.isFinite(value) ? rate.format(value) + " ID/s" : "—";
        tooltip.textContent = [clock.format(sample.timestamp), "号段  " + displayRate(sample.segment),
            "Snowflake  " + displayRate(sample.snowflake)].join("\n");
        const anchor = x + canvas.offsetLeft;
        const right = anchor + 12;
        const left = right + tooltip.offsetWidth <= chart.clientWidth ? right : anchor - tooltip.offsetWidth - 12;
        tooltip.style.left = Math.max(0, left) + "px";
        tooltip.style.top = (canvas.offsetTop + plot.top + 4) + "px";
    }

    function select(sample) {
        const time = sample?.timestamp ?? null;
        if (time !== selectedTime) {
            selectedTime = time;
            paint();
        }
    }

    canvas.addEventListener("pointermove", event => {
        if (!plot || !visible.length) return;
        const bounds = canvas.getBoundingClientRect();
        const x = event.clientX - bounds.left;
        const y = event.clientY - bounds.top;
        if (x < plot.left || x > plot.right || y < plot.top || y > plot.bottom) {
            select(null);
            return;
        }
        const time = start + ((x - plot.left) / (plot.right - plot.left)) * (end - start);
        const nearest = visible.reduce((best, sample) =>
            Math.abs(sample.timestamp - time) < Math.abs(best.timestamp - time) ? sample : best);
        select(nearest);
    });
    canvas.addEventListener("pointerleave", () => select(null));
    chart.addEventListener("blur", () => select(null));
    chart.addEventListener("keydown", event => {
        if (!visible.length) return;
        const index = visible.findIndex(item => item.timestamp === selectedTime);
        switch (event.key) {
            case "Home": select(visible[0]); break;
            case "End": select(visible.at(-1)); break;
            case "ArrowLeft": select(visible[index < 0 ? visible.length - 1 : Math.max(0, index - 1)]); break;
            case "ArrowRight": select(visible[Math.min(visible.length - 1, index + 1)]); break;
            case "Escape": select(null); break;
            default: return;
        }
        event.preventDefault();
    });
    new MutationObserver(paint).observe(document.documentElement, { attributeFilter: ["data-theme"] });
    new ResizeObserver(paint).observe(canvas);
    window.addEventListener("resize", paint);
    window.RainTrend = { draw };
})();
