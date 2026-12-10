-- Tài khoản Người dùng và tài khoản nội bộ tách riêng nên email chỉ cần duy nhất trong từng loại:
-- một người vừa là bệnh nhân vừa là nhân viên dùng được cùng một email cho cả hai tài khoản.
-- email_key gắn tiền tố theo loại (U: Người dùng, S: nội bộ); email NULL thì email_key NULL, UNIQUE bỏ qua NULL.
ALTER TABLE users
  DROP INDEX uq_users_email,
  ADD COLUMN email_key VARCHAR(710) GENERATED ALWAYS AS (CONCAT(CASE WHEN role = 'USER' THEN 'U:' ELSE 'S:' END, email)) STORED,
  ADD UNIQUE KEY uq_users_email_key (email_key),
  ADD KEY ix_users_email (email);
