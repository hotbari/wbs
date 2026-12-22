-- 리프레시 토큰 조회용 selector.
--
-- 기존에는 bcrypt 해시로 토큰을 찾을 수 없어(같은 입력도 매번 다른 해시) 활성 토큰을
-- 전부 불러와 순회 비교했다. bcrypt 는 의도적으로 느리므로 토큰이 쌓일수록 재발급이
-- 선형으로 느려지고, 이미 폐기된 토큰은 조회 대상에서 빠져 재사용 탐지도 불가능했다.
--
-- 원본 토큰을 "<selector>.<secret>" 으로 바꾼다. selector 는 평문으로 저장해 한 행만
-- 찾는 데 쓰고, 검증은 secret 의 bcrypt 해시로 한다.

-- 기존 행은 selector 를 복원할 수 없다(bcrypt 역산 불가). 전부 지워 재로그인을 유도한다.
-- 액세스 토큰은 15분 뒤 만료되므로 영향은 재로그인뿐이다.
DELETE FROM refresh_tokens;

ALTER TABLE refresh_tokens ADD COLUMN selector VARCHAR(64) NOT NULL;
ALTER TABLE refresh_tokens ADD CONSTRAINT refresh_tokens_selector_key UNIQUE (selector);
