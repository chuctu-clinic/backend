-- Mã xác nhận khi Quản trị viên thao tác trên tài khoản Quản trị viên khác (gửi tới email người thao tác)
ALTER TABLE verification_codes DROP CHECK ck_verification_codes_purpose;
ALTER TABLE verification_codes ADD CONSTRAINT ck_verification_codes_purpose
  CHECK (purpose IN ('REGISTER', 'NEW_DEVICE', 'RESET_PASSWORD', 'CHANGE_EMAIL', 'ADMIN_ACTION'));
