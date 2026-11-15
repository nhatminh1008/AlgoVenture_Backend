# Unity Game Data and ERD Report

> **Đề xuất ERD lịch sử, trước V24.** Báo cáo được giữ để đối chiếu các phương án thiết kế; không phải schema đã triển khai. Danh mục hiện hành có 34 bài; log giữ tên `learning_attempts`/`learning_interactions`. Schema V24 có 22 bảng nghiệp vụ, bao gồm profile trong `app_users`; xem [DATABASE.md](DATABASE.md) và [README.md](README.md).

## Scope and main conclusion

Unity currently has three playable algorithm lessons: Bubble Sort, Selection Sort, and Insertion Sort. It also has a curriculum map, account profile, streak, progress, medals, classroom assignments, quizzes, and an adaptive Bubble-practice flow.

The database should be the source of truth for authenticated learner identity, curriculum, server-issued challenges, attempts, event replay, completion, classroom progress, and recommendations. Device-local JSON should only retain guest progress, UI preferences, and offline requests waiting to synchronize.

Do not persist Unity runtime objects, animations, drag positions, sound clips, or a `BubbleTrace` object. Persist immutable facts and event logs that allow the Java backend to reconstruct or validate the result.

## Evidence from the Unity client

| Unity behavior | Data implication |
|---|---|
| `GameAccountService` loads `GET /api/game/me/state` | Backend must return profile, completed lessons, lesson rules, and enough history to render the map/profile. |
| `PlayerProfile` shows name, avatar, avatar image, practice days, and streak | Persist learner profile; derive distinct practice dates from valid activity rather than trusting a client date list. |
| World map locks lessons using prerequisites | Persist lesson catalog and prerequisite relations; do not hard-code the full graph in Unity only. |
| Bubble level Hard requests a server challenge | Persist the generated challenge and its input before accepting an attempt. |
| Bubble sends ordered move/lifecycle events with a before-snapshot | Persist an attempt header and append-only interactions; validate sequence, timing, and state on the server. |
| Selection/Insertion only queue completion at Hard level today | Store verified completion now; add their full event logs only when Unity starts uploading them. |
| Unity keeps pending JSON files while offline | Every write API must be idempotent with client-generated UUIDs. |

## Recommended ERD

```text
app_users 1---1 learner_profiles
app_users 1---* learner_sessions

topics 1---* lessons
lessons *---* lessons                 via lesson_prerequisites

app_users 1---* game_attempts
lessons 1---* game_attempts
game_challenges 1---0..1 game_attempts
game_attempts 1---* game_events

app_users 1---* lesson_progress
lessons 1---* lesson_progress
app_users 1---* learner_activity_days

classrooms 1---* assignments
assignments *---* lessons             via assignment_lessons
assignments 1---* game_attempts       nullable assignment_id
assignments 1---* assignment_progress

app_users 1---* adaptive_recommendations
practice_exercises 1---* adaptive_recommendations
```

`app_users`, `classrooms`, `enrollments`, `assignments`, `quizzes`, `quiz_attempts`, and `materials` already exist. The game tables below either already exist under older names or are the target normalized form for new code.

## Tables and fields to keep or add

### 1. Identity and learner profile

**`app_users`** — keep as the canonical account table.

```text
id UUID/CHAR(36) PK
email VARCHAR(254) UNIQUE NOT NULL
name VARCHAR(100) NOT NULL
password_hash VARCHAR(100) NOT NULL
role SMALLINT NOT NULL                 -- 0 admin, 1 instructor, 2 learner
status SMALLINT NOT NULL               -- 0 active, 1 pending, 2 suspended, 3 deactivated
date_of_birth DATE NULL
phone VARCHAR(20) NULL
address VARCHAR(255) NULL
joined_at TIMESTAMPTZ NOT NULL
```

**`learner_profiles`** — one row only for a learner. It already exists and should remain separate from staff profile fields.

```text
user_id UUID/CHAR(36) PK FK -> app_users(id)
game_id BIGINT UNIQUE                  -- optional public numeric player ID
display_name VARCHAR(24) NOT NULL
avatar_code VARCHAR(20) NOT NULL       -- fox, buta; whitelist in service
avatar_image_url VARCHAR(500) NULL     -- preferred over storing base64 in PostgreSQL
updated_at TIMESTAMPTZ NOT NULL
```

Unity currently accepts a data-URI avatar up to 500 KB. For production, upload the image to object storage and store only `avatar_image_url` plus optional `avatar_image_updated_at`. Avoid a base64 TEXT column because it increases database size, backup size, and query cost.

**`learner_sessions`** — keep only if server-side JWT/session revocation is required.

```text
token_hash CHAR(64) PK
user_id UUID/CHAR(36) FK -> app_users(id)
expires_at TIMESTAMPTZ NOT NULL
revoked_at TIMESTAMPTZ NULL
created_at TIMESTAMPTZ NOT NULL
```

### 2. Curriculum and rules

The current `algorithms.config` JSON and `curriculum.json` are enough for a small prototype. For ERD and long-term maintainability, normalize the queryable parts.

**`topics`**

```text
id VARCHAR(40) PK                     -- sorting, stack, queue, tree...
title VARCHAR(100) NOT NULL
display_order SMALLINT NOT NULL
published BOOLEAN NOT NULL
```

**`lessons`**

```text
id VARCHAR(50) PK                     -- bubble, selection, insertion...
topic_id VARCHAR(40) FK -> topics(id)
title VARCHAR(100) NOT NULL
algorithm_type VARCHAR(30) NOT NULL    -- bubble_sort, selection_sort...
status SMALLINT NOT NULL                -- draft, published, retired
has_playable_content BOOLEAN NOT NULL
display_order SMALLINT NOT NULL
rule_config JSONB NOT NULL              -- time limits, input bounds, stage policy
created_at TIMESTAMPTZ NOT NULL
updated_at TIMESTAMPTZ NOT NULL
```

**`lesson_prerequisites`**

```text
lesson_id VARCHAR(50) FK -> lessons(id)
prerequisite_lesson_id VARCHAR(50) FK -> lessons(id)
PRIMARY KEY (lesson_id, prerequisite_lesson_id)
```

This table is essential for the World Map because Unity calls `CanPlay(prerequisites)` before allowing a lesson to open. Reject circular prerequisite graphs in `CatalogService`.

### 3. Server-issued challenge and game attempt

Use one generic attempt model for every algorithm. Bubble-specific fields remain in JSON until another game needs the same field; do not create a table per algorithm prematurely.

**`game_challenges`** — replaces/extends the current `bubble_challenges` table.

```text
id UUID/CHAR(36) PK                   -- returned as clientAttemptId for Bubble today
user_id UUID/CHAR(36) FK -> app_users(id)
lesson_id VARCHAR(50) FK -> lessons(id)
assignment_id UUID/CHAR(36) NULL FK -> assignments(id)
exercise_id VARCHAR(80) NULL FK -> practice_exercises(id)
recommendation_id UUID/CHAR(36) NULL FK -> adaptive_recommendations(id)
difficulty SMALLINT NOT NULL          -- easy/medium/hard code
input_json JSONB NOT NULL              -- exact input array issued by server
rules_snapshot JSONB NOT NULL          -- time limit and config used for this attempt
issued_at TIMESTAMPTZ NOT NULL
expires_at TIMESTAMPTZ NULL
consumed_at TIMESTAMPTZ NULL
```

**`game_attempts`** — replaces the generic responsibility of current `learning_attempts`.

```text
id UUID/CHAR(36) PK                   -- client-generated for non-issued attempts, server-issued for challenges
user_id UUID/CHAR(36) FK -> app_users(id)
challenge_id UUID/CHAR(36) NULL UNIQUE FK -> game_challenges(id)
lesson_id VARCHAR(50) FK -> lessons(id)
assignment_id UUID/CHAR(36) NULL FK -> assignments(id)
source SMALLINT NOT NULL               -- map, classroom, supplementary
mode SMALLINT NOT NULL                 -- play; reserve demo if ever persisted
difficulty SMALLINT NOT NULL
engine_version VARCHAR(30) NOT NULL    -- bubble-v1
input_json JSONB NOT NULL
started_at TIMESTAMPTZ NOT NULL
received_at TIMESTAMPTZ NOT NULL
ended_at TIMESTAMPTZ NULL
status SMALLINT NOT NULL               -- in_progress, completed, abandoned, timed_out, rejected
elapsed_ms INTEGER NULL
event_count INTEGER NOT NULL DEFAULT 0
mistake_count INTEGER NOT NULL DEFAULT 0
correct_decision_count INTEGER NOT NULL DEFAULT 0
summary_json JSONB NULL                -- replay result/metrics; never source of truth
UNIQUE (user_id, id)
```

The server must validate the challenge input, assignment ownership, rules snapshot, lifecycle, monotonic elapsed time, and terminal state. It must not accept a client claim of `completed` without replaying the relevant event stream.

**`game_events`** — append-only server receipt of interaction events. This is required now for Bubble Sort.

```text
attempt_id UUID/CHAR(36) FK -> game_attempts(id)
sequence_no INTEGER NOT NULL
event_id UUID/CHAR(36) NOT NULL
kind SMALLINT NOT NULL                 -- move, pause, resume, completed, abandoned, timed_out
occurred_at TIMESTAMPTZ NOT NULL
elapsed_ms INTEGER NOT NULL
input_method SMALLINT NULL             -- mouse, touch, pen, keyboard
payload_json JSONB NOT NULL            -- itemId, targetIndex, reason, before snapshot
evaluation_json JSONB NOT NULL         -- server result: correct, expected action, after snapshot
received_at TIMESTAMPTZ NOT NULL
PRIMARY KEY (attempt_id, sequence_no)
UNIQUE (attempt_id, event_id)
```

For Bubble, `payload_json` contains `itemId`, `targetIndex`, `reason`, and the `before` snapshot. Keep raw payload and server evaluation separately; this supports audits, teacher analytics, and rule-engine upgrades without trusting the client.

### 4. Progress, completion, streak, and medals

**`lesson_progress`** — this should become the read model for the map and profile.

```text
user_id UUID/CHAR(36) FK -> app_users(id)
lesson_id VARCHAR(50) FK -> lessons(id)
highest_stage SMALLINT NOT NULL DEFAULT 0
status SMALLINT NOT NULL               -- locked, available, in_progress, completed
first_completed_at TIMESTAMPTZ NULL
last_completed_at TIMESTAMPTZ NULL
best_attempt_id UUID/CHAR(36) NULL FK -> game_attempts(id)
attempt_count INTEGER NOT NULL DEFAULT 0
PRIMARY KEY (user_id, lesson_id)
```

`lesson_completions` can remain as an immutable history/audit table. `lesson_progress` is then updated transactionally when a completion is accepted. This prevents the World Map from repeatedly deriving progress from every raw attempt.

**`learner_activity_days`** — optional materialized table for streaks. It can be derived from accepted attempts, but this table simplifies profile reads.

```text
user_id UUID/CHAR(36) FK -> app_users(id)
activity_date DATE NOT NULL            -- Asia/Ho_Chi_Minh business date
first_activity_at TIMESTAMPTZ NOT NULL
last_activity_at TIMESTAMPTZ NOT NULL
PRIMARY KEY (user_id, activity_date)
```

Only insert a day after a valid accepted learning action, preferably a completed or meaningful submitted attempt. Do not accept `practiceDays` from Unity as authoritative.

**`achievement_definitions`** and **`learner_achievements`** are optional but recommended once medals are a product feature rather than computed UI art.

```text
achievement_definitions(id PK, code UNIQUE, title, description, criteria_json, active)
learner_achievements(user_id FK, achievement_id FK, earned_at, source_attempt_id NULL, PRIMARY KEY(user_id, achievement_id))
```

Current Unity medals are derived from: first finished lesson, completed topic, three-day streak, and all lessons complete. They can initially be derived server-side; persist awards once badge history/notifications are needed.

### 5. Classroom and assignment progress

Existing `assignments.lesson_ids` and `lesson_configs` JSON work, but the normalized ERD should use:

```text
assignment_lessons(
  assignment_id FK -> assignments(id),
  lesson_id FK -> lessons(id),
  sort_order SMALLINT NOT NULL,
  config_json JSONB NOT NULL,
  PRIMARY KEY (assignment_id, lesson_id)
)

assignment_progress(
  assignment_id FK -> assignments(id),
  user_id FK -> app_users(id),
  lesson_id FK -> lessons(id),
  status SMALLINT NOT NULL,
  completed_at TIMESTAMPTZ NULL,
  best_attempt_id UUID/CHAR(36) NULL FK -> game_attempts(id),
  PRIMARY KEY (assignment_id, user_id, lesson_id)
)
```

The current `assignment_completions` table can be migrated into `assignment_progress`. Keep assignment-specific completion separate from global lesson completion: a learner may already know Bubble Sort but must still submit a teacher-assigned Bubble challenge.

### 6. Adaptive practice

**`practice_exercises`** — normalize the current in-code `PracticeCatalogService` when instructors/admins need to manage it.

```text
id VARCHAR(80) PK
lesson_id VARCHAR(50) FK -> lessons(id)
version INTEGER NOT NULL
knowledge_component_id VARCHAR(100) NOT NULL
title VARCHAR(160) NOT NULL
description VARCHAR(1000) NOT NULL
difficulty SMALLINT NOT NULL
input_json JSONB NOT NULL
published BOOLEAN NOT NULL
UNIQUE (lesson_id, version, id)
```

**`adaptive_recommendations`** already exists. Add nullable `exercise_id`, `model_version`, `policy_version`, `predicted_correctness`, and `status` as first-class columns. Retain full request/response JSON only for audit/debug, not for normal reads.

**`learner_skill_mastery`** is optional for a real adaptive engine.

```text
user_id UUID/CHAR(36) FK -> app_users(id)
knowledge_component_id VARCHAR(100) NOT NULL
mastery NUMERIC(5,4) NOT NULL
observations INTEGER NOT NULL DEFAULT 0
last_observed_at TIMESTAMPTZ NULL
PRIMARY KEY (user_id, knowledge_component_id)
```

## Existing schema mapping

| Current table | Keep or evolve | Target |
|---|---|---|
| `app_users` | Keep | Numeric role/status codes, profile contact fields already added. |
| `learner_profiles` | Keep | Add `updated_at`; use URL instead of base64 avatar long term. |
| `practice_events` | Evolve | Use as immutable accepted completion history, or merge into `game_attempts` summary. |
| `learning_attempts` | Rename/evolve | `game_attempts`; add challenge, assignment, source, metrics, terminal timestamp. |
| `learning_interactions` | Rename/evolve | `game_events`; keep append-only semantics and uniqueness constraints. |
| `bubble_challenges` | Generalize | `game_challenges` with lesson/exercise/rule snapshots. |
| `lesson_completions` | Keep | Immutable history; create `lesson_progress` for read performance. |
| `assignment_completions` | Evolve | `assignment_progress` with status and best attempt reference. |
| `algorithms` | Evolve | Split into `topics`, `lessons`, and `lesson_prerequisites` when content becomes admin-managed. |

## Required constraints and indexes

- `game_attempts(user_id, received_at DESC)` for history/profile.
- `game_events(attempt_id, sequence_no)` primary key and `(attempt_id, event_id)` unique for retry safety.
- `game_challenges(user_id, issued_at DESC)` and a partial index for unused/non-expired challenges if PostgreSQL is used.
- `lesson_progress(user_id, lesson_id)` primary key.
- `learner_activity_days(user_id, activity_date DESC)` primary key.
- `assignment_progress(assignment_id, user_id)` for instructor dashboards.
- Foreign keys from attempts/challenges to user, lesson, assignment, exercise, and recommendation where applicable.
- Check constraints or Java enum validation for all small status/type columns.
- Idempotency: unique `(user_id, client_request_id)` for recommendation and `(user_id, client_attempt_id)` for uploads.

## Important integration corrections before implementing more tables

1. **User ID type mismatch:** Unity deserializes `userId` as `long`, while the Java backend currently returns UUID strings. Change Unity `AuthResponse.UserId` and `AuthSession.UserId` to `string`, or return a separate numeric `gameId`. Do not parse the account UUID as a number.

2. **Completion evidence differs by lesson:** Bubble Hard completion is backed by a server-issued challenge and replayed event log. Selection and Insertion currently send only `{clientAttemptId, lessonId, stage}`. Do not represent all three as equally verified until Unity uploads events or the backend issues signed challenge receipts for the latter two.

3. **Time zone:** Streak days must be calculated consistently in `Asia/Ho_Chi_Minh`; store timestamps in UTC/TIMESTAMPTZ and derive the business date on the server.

4. **Settings:** `soundEnabled` is device preference in Unity. Keep it local unless cross-device settings are a deliberate product requirement; then use `user_preferences(user_id, sound_enabled, updated_at)`.

5. **JSON use:** JSONB is appropriate for versioned game input, rules snapshots, raw events, and algorithm-specific payloads. Do not store queryable relationships such as prerequisites, assigned lessons, or progress only inside JSON.

## Recommended implementation order

1. Resolve the Unity UUID `userId` mismatch and finalize the API contract.
2. Retain existing Bubble tables, rename only in a planned migration, and add missing attempt/challenge columns.
3. Add `lesson_progress` and `learner_activity_days`; populate from accepted historical rows.
4. Normalize `assignment_lessons` and `assignment_progress` while retaining a migration/read compatibility path for current JSON columns.
5. Add `topics`, `lessons`, and `lesson_prerequisites` when the curriculum is edited from the portal rather than shipped as JSON/ScriptableObject.
6. Add full Selection/Insertion event uploads before treating their Hard completion as anti-cheat verified.
