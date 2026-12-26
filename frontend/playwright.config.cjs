const { defineConfig } = require("@playwright/test");
module.exports = defineConfig({
  testDir: "tests",
  timeout: 45000,
  workers: 1,
  use: {
    baseURL: "http://127.0.0.1:18080",
    channel: "chrome",
    headless: true,
    screenshot: "only-on-failure",
    viewport: { width: 1366, height: 850 },
  },
});
