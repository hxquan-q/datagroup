import { chromium } from "playwright";
const browser = await chromium.connectOverCDP("http://localhost:29229");
const ctx = browser.contexts()[0] ?? (await browser.newContext());
const page = await ctx.newPage();
await page.goto("http://localhost:5173/mcp-services", { waitUntil: "networkidle" }).catch(() => {});
await page.waitForTimeout(2000);
// click first service row link
const link = page.locator('a[href*="mcp-service"], .el-table__row').first();
await link.click().catch(() => {});
await page.waitForTimeout(2000);
// click playground tab (试炼场)
await page
  .locator("text=试炼场")
  .first()
  .click()
  .catch(() => {});
await page.waitForTimeout(2000);
await page.screenshot({ path: "/tmp/pg-final.png", fullPage: false });
console.log("url:", page.url());
