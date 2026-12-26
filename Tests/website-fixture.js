// Only included by verify-live.py in a temporary copy of the local test site.
// The app never supplies a password to the site. No CAPTCHA actions here.
(async () => {
  if (location.origin !== "http://127.0.0.1:18955" || location.pathname !== "/login") return;
  document.title = "本机自动回归测试 · 无需输入任何信息";
  const notice = document.createElement("div");
  notice.textContent = document.title;
  notice.style.cssText = "position:fixed;inset:0;z-index:999999;background:#f5f5f5;color:#171717;display:grid;place-items:center;font:16px sans-serif";
  document.body.appendChild(notice);
  const config = await (await fetch("/api/auth/config")).json();
  if (config.captcha || !config.hasUsers) return;
  const fields = {username: TEST_USERNAME, "current-password": TEST_PASSWORD};
  for (let tick = 0; tick < 45; tick++) {
    const form = document.querySelector("form");
    if (form && form.querySelector("input[type=password]")) {
      if (document.querySelector("cap-widget")) return;
      for (const [autocomplete, value] of Object.entries(fields)) {
        const input = autocomplete === "username" ? form.querySelector("input:not([type=password]):not([type=hidden])") : form.querySelector("input[type=password]");
        if (!input) return;
        input.value = value;
        input.dispatchEvent(new Event("input", {bubbles:true}));
      }
      await new Promise(resolve => setTimeout(resolve, 80));
      form.requestSubmit();
      return;
    }
    await new Promise(resolve => setTimeout(resolve, 60));
  }
})();
