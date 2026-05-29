import { test, expect } from "@playwright/test";

// Run without the stored admin auth — this test exercises both admin and
// employee logins explicitly. Each login fills the placeholder-based form
// the rest of the suite uses (see auth.spec.ts / auth.setup.ts).
test.use({ storageState: { cookies: [], origins: [] } });

const ROOM_NAME = `E2E Room ${Date.now()}`;
const MEETING_TITLE = `E2E Meeting ${Date.now()}`;

async function login(page: import("@playwright/test").Page, email: string) {
  await page.goto("/login");
  await page.getByPlaceholder("you@company.com").fill(email);
  await page.getByPlaceholder("••••••••").fill("password");
  await page.getByRole("button", { name: "로그인" }).click();
  await page.waitForURL("**/employees", { timeout: 15000 });
}

async function logout(page: import("@playwright/test").Page) {
  await page.context().clearCookies();
  await page.evaluate(() => localStorage.clear());
}

test.describe("Meeting room booking", () => {
  test("admin creates room, books it, conflict on employee retry", async ({ page }) => {
    // ---- Admin: login + create a fresh room ----
    await login(page, "dohyun.kim@company.com");
    await page.goto("/admin/rooms");
    await expect(page.getByRole("heading", { name: "회의실 관리" })).toBeVisible();

    await page.getByPlaceholder("이름").fill(ROOM_NAME);
    await page.getByPlaceholder("수용 인원").fill("5");
    await page.getByRole("button", { name: /추가/ }).click();
    await expect(page.getByText(ROOM_NAME)).toBeVisible({ timeout: 10000 });

    // ---- Admin: open /bookings, click a day cell on the new room ----
    await page.goto("/bookings");
    await expect(page.getByRole("heading", { name: "회의실 예약" })).toBeVisible();

    // DayRoomGrid renders each cell as <button role="gridcell" aria-label="<RoomName> <H>:00">.
    // 14:00 should be free on a brand-new room.
    await page.getByRole("gridcell", { name: `${ROOM_NAME} 14:00` }).first().click();

    // BookingFormModal opens with roomId + startAt/endAt prefilled.
    await page.getByLabel("제목").fill(MEETING_TITLE);
    await page.getByRole("button", { name: "저장" }).click();

    // The new booking block carries the title text inside the day grid.
    await expect(page.getByText(MEETING_TITLE).first()).toBeVisible({ timeout: 10000 });

    // ---- Toggle to week view; same booking visible ----
    await page.getByRole("button", { name: "주" }).click();
    await expect(page.getByText(MEETING_TITLE).first()).toBeVisible();

    // ---- Back to day, log out, log in as employee ----
    await page.getByRole("button", { name: "일" }).click();
    await logout(page);

    // ---- Employee: try a colliding 14:00 booking on the same room ----
    await login(page, "donghyun.seo@company.com");
    await page.goto("/bookings");
    // 14:00 cell is covered by the existing booking block — click 15:00 instead;
    // BookingFormModal will prefill 15:00–16:00, which overlaps 14:00–15:00? No,
    // 15:00 start == 14:00 end (half-open). Use 14:30 to actually overlap.
    // Easiest: click 15:00 then edit the time manually.
    await page.getByRole("gridcell", { name: `${ROOM_NAME} 15:00` }).first().click();
    // Override start to 14:30 to force overlap with admin's 14:00-15:00 booking.
    const startInput = page.locator('input[type="datetime-local"]').first();
    const original = await startInput.inputValue();
    const overlapStart = original.replace(/T15:00$/, 'T14:30');
    await startInput.fill(overlapStart);
    await page.getByLabel("제목").fill("Conflict Attempt");
    await page.getByRole("button", { name: "저장" }).click();

    // Inline error rendered by BookingFormModal on 409.
    await expect(
      page.getByText("해당 시간에 이미 다른 예약이 있어요"),
    ).toBeVisible({ timeout: 10000 });
  });
});
