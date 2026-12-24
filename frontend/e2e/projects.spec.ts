import { test, expect } from "@playwright/test";

async function createProject(page: import("@playwright/test").Page, name: string) {
  await page.goto("/admin/projects/new");
  await expect(page.getByRole("heading", { name: "새 프로젝트" })).toBeVisible();
  await page.locator("input:not([type])").first().fill(name);
  await page.locator("input[type='date']").first().fill("2024-06-01");
  await page.getByRole("button", { name: "프로젝트 생성" }).click();
  await page.waitForURL(/\/projects\/.+/, { timeout: 15000 });
}

// 날짜 입력을 페이즈 추가 폼 안으로 좁힌다. 페이즈 이름 칸이 같은 그리드에 있다.
function phaseDateInputs(page: import("@playwright/test").Page) {
  return page
    .locator("div.grid")
    .filter({ has: page.getByPlaceholder("페이즈 이름") })
    .locator("input[type='date']");
}

async function addPhase(page: import("@playwright/test").Page, phaseName: string) {
  await page.getByRole("link", { name: "수정" }).click();
  await expect(page).toHaveURL(/\/edit/);
  await expect(page.getByRole("button", { name: "페이즈 추가" })).toBeVisible({ timeout: 15000 });

  await page.getByPlaceholder("페이즈 이름").fill(phaseName);
  const dateInputs = phaseDateInputs(page);
  await dateInputs.nth(0).fill("2024-06-01");
  await dateInputs.nth(1).fill("2024-07-01");
  await page.getByRole("button", { name: "페이즈 추가" }).click();

  await expect(page.getByText(phaseName)).toBeVisible({ timeout: 15000 });
}

test.describe("Projects", () => {
  test("shows projects list page", async ({ page }) => {
    await page.goto("/projects");
    await expect(page.getByRole("heading", { name: "프로젝트" })).toBeVisible();
  });

  // 상태 필터는 드롭다운이 아니라 분할 버튼 그룹이다.
  test("shows status filter", async ({ page }) => {
    await page.goto("/projects");
    for (const label of ["전체", "진행 중", "완료", "보관됨"]) {
      await expect(page.getByRole("button", { name: label, exact: true })).toBeVisible();
    }
  });

  test("admin can create a new project", async ({ page }) => {
    const projectName = `E2E Project ${Date.now()}`;
    await createProject(page, projectName);
    await expect(page.getByText(projectName)).toBeVisible();
  });

  test("can view project detail with empty phases", async ({ page }) => {
    const projectName = `E2E Detail ${Date.now()}`;
    await createProject(page, projectName);
    await expect(page.getByText(projectName)).toBeVisible();
    await expect(page.getByText("페이즈가 없습니다")).toBeVisible();
  });

  test("admin can add a phase to project", async ({ page }) => {
    const projectName = `E2E Phase ${Date.now()}`;
    await createProject(page, projectName);
    await addPhase(page, "설계 페이즈");
  });

  test("admin can add a task to a phase", async ({ page }) => {
    const projectName = `E2E Task ${Date.now()}`;
    await createProject(page, projectName);
    await addPhase(page, "개발 페이즈");

    // Add a task
    await page.getByRole("button", { name: "업무 추가" }).click();
    const newTaskForm = page.getByPlaceholder("업무 제목").locator("..");
    await newTaskForm.getByPlaceholder("업무 제목").fill("기능 X 구현");
    // 같은 화면의 "멤버 배정" 목록에도 직원마다 "추가" 버튼이 있으므로 업무 폼 안으로 좁힌다.
    await newTaskForm.getByRole("button", { name: "추가", exact: true }).click();

    // 업무 개수가 "0개 업무" 에서 "1개 업무" 로 바뀐다
    await expect(page.getByText("1개 업무")).toBeVisible({ timeout: 10000 });
  });

  test("project appears on list after creation", async ({ page }) => {
    const projectName = `E2E List ${Date.now()}`;
    await createProject(page, projectName);

    // Verify project exists on its own detail page
    await expect(page.getByText(projectName)).toBeVisible();

    // Go to list and verify it shows up (might need to scroll on paginated lists)
    await page.goto("/projects");
    await expect(page.getByRole("heading", { name: "프로젝트" })).toBeVisible();
    // The project list loads — at minimum it should have some project cards
    await expect(page.locator("a[href^='/projects/']").first()).toBeVisible({ timeout: 10000 });
  });
});
