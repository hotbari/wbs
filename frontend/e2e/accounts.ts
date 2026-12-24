/**
 * V13 마이그레이션이 넣는 시드 계정.
 *
 * V13 은 앞선 시드를 전부 지우고 다시 넣는다(`DELETE FROM users`). 그래서 V12 가 만들던
 * admin@test.com · employee@test.com 은 더 이상 존재하지 않는다. 계정을 스펙마다 적어 두면
 * 시드가 바뀔 때 또 어긋나므로 여기 한 곳에만 둔다.
 */
export const ADMIN = { email: "dohyun.kim@company.com", password: "password" };
export const EMPLOYEE = { email: "yujin.choi@company.com", password: "password" };
