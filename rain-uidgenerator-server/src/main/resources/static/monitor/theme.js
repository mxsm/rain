(() => {
    "use strict";

    const storageKey = "rain.monitor.theme";
    const root = document.documentElement;
    const queryTheme = new URLSearchParams(location.search).get("theme");

    function initialTheme() {
        if (queryTheme === "light" || queryTheme === "dark") return queryTheme;
        try {
            return localStorage.getItem(storageKey) === "light" ? "light" : "dark";
        } catch {
            return "dark";
        }
    }

    function applyTheme(theme) {
        root.dataset.theme = theme;
        document.querySelector('meta[name="color-scheme"]').content = theme;
        const light = theme === "light";
        const background = light ? "#245fc2" : "#86beff";
        const stroke = light ? "#ffffff" : "#11263e";
        const icon = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><rect width="40" height="40" rx="9" fill="${background}"/><path d="m9 23 8-15m-2 24L27 9m-3 23 7-14" fill="none" stroke="${stroke}" stroke-width="4" stroke-linecap="round"/></svg>`;
        document.querySelector('link[rel="icon"]').href = "data:image/svg+xml," + encodeURIComponent(icon);
    }

    function updateButton(button) {
        const dark = root.dataset.theme === "dark";
        const destination = dark ? "浅色模式" : "深色模式";
        button.querySelector("use").setAttribute("href", dark ? "#i-sun" : "#i-moon");
        button.querySelector("span").textContent = destination;
        button.title = "切换到" + destination;
        button.setAttribute("aria-label", button.title);
    }

    applyTheme(initialTheme());

    document.addEventListener("DOMContentLoaded", () => {
        const button = document.getElementById("theme-toggle");
        updateButton(button);
        button.addEventListener("click", () => {
            const theme = root.dataset.theme === "dark" ? "light" : "dark";
            applyTheme(theme);
            updateButton(button);
            try {
                localStorage.setItem(storageKey, theme);
            } catch {
                // Keep the chosen theme for this page when storage is unavailable.
            }
            const url = new URL(location.href);
            if (url.searchParams.has("theme")) {
                url.searchParams.set("theme", theme);
                history.replaceState(history.state, "", url);
            }
        });
    });
})();
