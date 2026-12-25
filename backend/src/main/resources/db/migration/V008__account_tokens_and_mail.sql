-- One-time account tokens (password reset, e-mail verification). Only the SHA-256 hash is stored.
CREATE TABLE user_token (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('PASSWORD_RESET', 'EMAIL_VERIFY')),
  token_hash VARCHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_user_token_user ON user_token (user_id, purpose);

ALTER TABLE app_user ADD COLUMN email_verified_at TIMESTAMPTZ;
ALTER TABLE app_user ADD COLUMN notify_email BOOLEAN NOT NULL DEFAULT TRUE;
-- Users who joined through an accepted invitation proved control of the mailbox.
UPDATE app_user SET email_verified_at = created_at
 WHERE lower(email) IN (SELECT lower(email) FROM invitation WHERE accepted_at IS NOT NULL);
