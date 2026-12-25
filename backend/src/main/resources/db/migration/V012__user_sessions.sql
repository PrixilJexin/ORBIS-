-- One row per signed-in device. The id is the refresh-token family; access tokens carry it as "sid", so revoking a
-- session ends it at once rather than when the access token expires.
CREATE TABLE user_session (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  user_agent VARCHAR(500),
  ip_address VARCHAR(64),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_used_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  revoked_at TIMESTAMPTZ
);
CREATE INDEX ix_user_session_user ON user_session (user_id, last_used_at DESC);

-- Sessions that exist from before: one row per refresh-token family that still has a usable token.
INSERT INTO user_session (id, user_id, created_at, last_used_at, expires_at)
SELECT family_id, min(user_id::text)::uuid, min(created_at), max(created_at), max(expires_at)
FROM refresh_token
WHERE revoked_at IS NULL AND rotated_at IS NULL AND expires_at > now()
GROUP BY family_id;
