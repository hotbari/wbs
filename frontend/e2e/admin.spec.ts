import { test, expect } from "@playwright/test";

test.describe("Admin Pages", () => {
  test("dashboard shows stats", async ({ page }) => {
    await page.goto("/admin/dashboard");
    await expect(page.getByText("활성 직원")).toBeVisible();
    await expect(page.getByText("평균 할당률")).toBeVisible();
  });

  test("skills page shows skill management", async ({ page }) => {
    await page.goto("/admin/skills");
    await expect(page.getByPlaceholder("스킬 이름")).toBeVisible();
    await expect(page.getByPlaceholder("카테고리")).toBeVisible();
  });

  test("can add a skill", async ({ page }) => {
    const skillName = `E2E Skill ${Date.now()}`;
    await page.goto("/admin/skills");

    await page.getByPlaceholder("스킬 이름").fill(skillName);
    await page.getByPlaceholder("카테고리").fill("Testing");
    await page.getByRole("button", { name: "추가" }).click();

    await expect(page.getByText(skillName)).toBeVisible({ timeout: 10000 });
  });

  test("allocations page loads", async ({ page }) => {
    await page.goto("/admin/allocations");
    await expect(page.getByRole("heading", { name: "배정 관리" })).toBeVisible();
    await expect(page.getByRole("button", { name: "배정 추가" })).toBeVisible();
  });
});
