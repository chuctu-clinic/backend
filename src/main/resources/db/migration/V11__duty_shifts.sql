-- Lịch trực: mỗi dòng là một nhân viên trực một ca của một ngày.
CREATE TABLE duty_shifts (
  id BIGINT NOT NULL AUTO_INCREMENT,
  duty_date DATE NOT NULL,
  shift VARCHAR(10) NOT NULL,
  user_id BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_duty (duty_date, shift, user_id),
  KEY ix_duty_day (duty_date, shift),
  CONSTRAINT fk_duty_user FOREIGN KEY (user_id) REFERENCES users (id),
  CONSTRAINT ck_duty_shift CHECK (shift IN ('MORNING', 'AFTERNOON'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_as_ci;
