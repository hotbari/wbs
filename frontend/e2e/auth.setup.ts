import { test as setup, expect } from "@playwright/test";

const adminAuthFile = "e2e/.auth/admin.json";
const employeeAuthFile = "e2e/.auth/employee.json";

setup("authenticate as admin", async ({ page }) => {
  await page.goto("/login");
  await page.getByPlaceholder("you@company.com").fill("dohyun.kim@company.com");
  await page.getByPlaceholder("••••••••").fill("password");
  await page.getByRole("button", { name: "로그인" }).click();

  // Wait for redirect and page to fully load
  await page.waitForURL("**/employees", { timeout: 15000 });
  await expect(page.getByRole("heading", { name: "직원 목록" })).toBeVisible({ timeout: 10000 });

  await page.context().storageState({ path: adminAuthFile });
});

setup("authenticate as employee", async ({ page }) => {
  await page.goto("/login");
  await page.getByPlaceholder("Email").fill("employee@test.com");
  await page.getByPlaceholder("Password").fill("password");
  await page.getByRole("button", { name: /sign in/i }).click();

  await page.waitForURL("**/employees", { timeout: 15000 });
  await page.context().storageState({ path: employeeAuthFile });
});
