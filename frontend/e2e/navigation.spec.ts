import { test, expect } from "@playwright/test";

// "회의실" 과 "회의실 관리" 가 같은 내비게이션에 함께 있으므로 이름을 정확히 일치시킨다.
function navLink(page: import("@playwright/test").Page, name: string) {
  return page.locator("nav").getByRole("link", { name, exact: true });
}

test.describe("Navigation", () => {
  test("navbar shows all admin links", async ({ page }) => {
    await page.goto("/employees");

    await expect(navLink(page, "직원")).toBeVisible();
    await expect(navLink(page, "프로젝트")).toBeVisible();
    await expect(navLink(page, "할당")).toBeVisible();
    await expect(navLink(page, "스킬")).toBeVisible();
    await expect(navLink(page, "대시보드")).toBeVisible();
  });

  test("can navigate between pages", async ({ page }) => {
    await page.goto("/employees");

    // Go to Projects
    await navLink(page, "프로젝트").click();
    await expect(page).toHaveURL(/\/projects/);
    await expect(page.getByRole("heading", { name: "프로젝트" })).toBeVisible();

    // Go to Skills
    await navLink(page, "스킬").click();
    await expect(page).toHaveURL(/\/admin\/skills/);

    // Go to Dashboard
    await navLink(page, "대시보드").click();
    await expect(page).toHaveURL(/\/admin\/dashboard/);

    // Go to Allocations
    await navLink(page, "할당").click();
    await expect(page).toHaveURL(/\/admin\/allocations/);

    // Go back to Employees
    await navLink(page, "직원").click();
    await expect(page).toHaveURL(/\/employees/);
  });

  test("root path redirects to employees", async ({ page }) => {
    await page.goto("/");
    await expect(page).toHaveURL(/\/employees/);
  });
});
