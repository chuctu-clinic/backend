-- Tài khoản nội bộ đăng nhập bằng email, số điện thoại chỉ để liên lạc nên được trùng.
-- Số điện thoại chỉ duy nhất trong các tài khoản Người dùng (đăng nhập bằng số và mã OTP):
-- login_phone chỉ có giá trị khi vai trò là USER, UNIQUE bỏ qua NULL.
ALTER TABLE users
  DROP INDEX uq_users_phone,
  ADD COLUMN login_phone VARCHAR(20) GENERATED ALWAYS AS (CASE WHEN role = 'USER' THEN phone END) STORED,
  ADD UNIQUE KEY uq_users_login_phone (login_phone),
  ADD KEY ix_users_phone (phone);
