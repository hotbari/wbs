import { test, expect } from "@playwright/test";

test.describe("Employees", () => {
  test("shows employees list page", async ({ page }) => {
    await page.goto("/employees");
    await expect(page.getByRole("heading", { name: "직원 목록" })).toBeVisible();
  });

  test("shows Add Employee button for admin", async ({ page }) => {
    await page.goto("/employees");
    await expect(page.getByRole("button", { name: "직원 추가" })).toBeVisible();
  });

  test("search filters employees", async ({ page }) => {
    await page.goto("/employees");
    const searchInput = page.getByPlaceholder("이름으로 검색...");
    await expect(searchInput).toBeVisible();
    await searchInput.fill("zzznonexistent");
    await expect(page.getByText("직원을 찾을 수 없습니다")).toBeVisible();
  });

  test("can navigate to employee detail", async ({ page }) => {
    await page.goto("/employees");
    const firstCard = page.locator("a[href^='/employees/']").first();
    await firstCard.waitFor({ state: "visible", timeout: 10000 });
    await firstCard.click();
    await expect(page).toHaveURL(/\/employees\/.+/);
    await expect(page.getByText("상세 정보")).toBeVisible();
  });

  test("admin can create a new employee", async ({ page }) => {
    await page.goto("/admin/employees/new");
    await expect(page.getByRole("heading", { name: "직원 추가" })).toBeVisible();

    // 입력 순서: 이름, 이메일, 비밀번호, 전화번호, 부서, 팀, 직함, 등급
    const textInputs = page.locator("input:not([type='date']):not([type='hidden'])");
    await textInputs.nth(0).fill("E2E Test User");              // 이름
    await textInputs.nth(1).fill(`e2e-${Date.now()}@test.com`); // 이메일
    await textInputs.nth(2).fill("testpassword123");             // 비밀번호
    await textInputs.nth(3).fill("010-1234-5678");               // 전화번호
    await textInputs.nth(4).fill("QA");                          // 부서
    // nth(5) = 팀 - 선택 항목이라 생략
    await textInputs.nth(6).fill("QA Engineer");                 // 직함
    // nth(7) = 등급 - 선택 항목이라 생략

    await page.locator("input[type='date']").fill("2024-01-15");

    await page.getByRole("button", { name: "저장" }).click();
    await page.waitForURL(/\/employees\/.+/, { timeout: 15000 });
    await expect(page.getByText("E2E Test User")).toBeVisible();
  });
});
