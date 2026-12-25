-- Two-factor sign-in with authenticator apps (TOTP, RFC 6238). Seeds are AES-GCM encrypted; recovery codes are hashed.
ALTER TABLE app_user ADD COLUMN mfa_secret_enc TEXT;
ALTER TABLE app_user ADD COLUMN mfa_pending_secret_enc TEXT;
ALTER TABLE app_user ADD COLUMN mfa_enabled_at TIMESTAMPTZ;
-- Last accepted 30-second step: a code can never be used twice.
ALTER TABLE app_user ADD COLUMN mfa_last_step BIGINT;

CREATE TABLE mfa_recovery_code (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  code_hash VARCHAR(64) NOT NULL UNIQUE,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_mfa_recovery_user ON mfa_recovery_code (user_id);

-- Second sign-in step: short-lived challenge after a correct password, limited number of attempts.
ALTER TABLE user_token DROP CONSTRAINT user_token_purpose_check;
ALTER TABLE user_token ADD CONSTRAINT user_token_purpose_check CHECK (purpose IN ('PASSWORD_RESET', 'EMAIL_VERIFY', 'MFA_CHALLENGE'));
ALTER TABLE user_token ADD COLUMN attempts INT NOT NULL DEFAULT 0;

ALTER TABLE organization ADD COLUMN require_mfa BOOLEAN NOT NULL DEFAULT FALSE;
