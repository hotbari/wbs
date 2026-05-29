-- Enable EXCLUDE USING gist on tstzrange overlap
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE meeting_rooms (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name        VARCHAR(100) NOT NULL UNIQUE,
    capacity    INT NOT NULL,
    location    VARCHAR(200),
    equipment   TEXT[] NOT NULL DEFAULT '{}',
    is_active   BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE room_bookings (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    room_id     UUID NOT NULL REFERENCES meeting_rooms(id),
    host_id     UUID NOT NULL REFERENCES employees(id),
    title       VARCHAR(200) NOT NULL,
    memo        TEXT,
    start_at    TIMESTAMPTZ NOT NULL,
    end_at      TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT room_bookings_end_after_start CHECK (end_at > start_at),
    CONSTRAINT room_bookings_no_overlap
        EXCLUDE USING gist (
            room_id WITH =,
            tstzrange(start_at, end_at, '[)') WITH &&
        )
);

CREATE INDEX idx_room_bookings_room_start ON room_bookings(room_id, start_at);
CREATE INDEX idx_room_bookings_host ON room_bookings(host_id);

CREATE TABLE room_booking_attendees (
    booking_id  UUID NOT NULL REFERENCES room_bookings(id) ON DELETE CASCADE,
    employee_id UUID NOT NULL REFERENCES employees(id),
    PRIMARY KEY (booking_id, employee_id)
);

CREATE INDEX idx_room_booking_attendees_employee ON room_booking_attendees(employee_id);

-- Dev seed rooms (matches V12/V13 convention; tests use independent setup)
INSERT INTO meeting_rooms (name, capacity, location, equipment) VALUES
    ('본관 301호', 8,  '본관 3층, 엘리베이터 옆',  ARRAY['프로젝터','화이트보드']),
    ('본관 302호', 4,  '본관 3층, 끝',           ARRAY['모니터']),
    ('별관 라운지', 20, '별관 1층',               ARRAY['프로젝터','마이크','화이트보드']);
