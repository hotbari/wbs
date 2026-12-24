import { test, expect } from "@playwright/test";
import { ADMIN, EMPLOYEE } from "./accounts";

// These tests don't use stored auth state
test.use({ storageState: { cookies: [], origins: [] } });

async function login(page: import("@playwright/test").Page, email: string, password: string) {
  await page.goto("/login");
  await page.getByPlaceholder("you@company.com").fill(email);
  await page.getByPlaceholder("••••••••").fill(password);
  await page.getByRole("button", { name: "로그인" }).click();
}

test.describe("Authentication", () => {
  test("redirects unauthenticated user to login", async ({ page }) => {
    await page.goto("/employees");
    await expect(page).toHaveURL(/\/login/);
  });

  test("shows login form", async ({ page }) => {
    await page.goto("/login");
    await expect(page.getByPlaceholder("you@company.com")).toBeVisible();
    await expect(page.getByPlaceholder("••••••••")).toBeVisible();
    await expect(page.getByRole("button", { name: "로그인" })).toBeVisible();
  });

  test("rejects invalid credentials", async ({ page }) => {
    await login(page, ADMIN.email, "wrongpassword");

    // Should stay on login page (not redirect to employees)
    await page.waitForTimeout(3000);
    await expect(page).toHaveURL(/\/login/);
  });

  test("admin can login successfully", async ({ page }) => {
    await login(page, ADMIN.email, ADMIN.password);

    await page.waitForURL("**/employees");
    await expect(page.getByRole("heading", { name: "직원 목록" })).toBeVisible();
  });

  test("employee can login", async ({ page }) => {
    await login(page, EMPLOYEE.email, EMPLOYEE.password);

    await page.waitForURL("**/employees");
    await expect(page.getByRole("heading", { name: "직원 목록" })).toBeVisible();
  });
});
