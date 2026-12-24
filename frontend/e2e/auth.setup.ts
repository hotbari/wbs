import { test as setup, expect } from "@playwright/test";
import { ADMIN } from "./accounts";

const adminAuthFile = "e2e/.auth/admin.json";

setup("authenticate as admin", async ({ page }) => {
  await page.goto("/login");
  await page.getByPlaceholder("you@company.com").fill(ADMIN.email);
  await page.getByPlaceholder("••••••••").fill(ADMIN.password);
  await page.getByRole("button", { name: "로그인" }).click();

  // Wait for redirect and page to fully load
  await page.waitForURL("**/employees", { timeout: 15000 });
  await expect(page.getByRole("heading", { name: "직원 목록" })).toBeVisible({ timeout: 10000 });

  await page.context().storageState({ path: adminAuthFile });
});
