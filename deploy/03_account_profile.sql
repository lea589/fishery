-- 在目标库执行一次，可重复执行。保留原有账号和授权。
CREATE TABLE IF NOT EXISTS account_profile (
    user_id BIGINT NOT NULL PRIMARY KEY,
    phone VARCHAR(24) NOT NULL DEFAULT '',
    email VARCHAR(254) NOT NULL DEFAULT '',
    last_login_at DATETIME(3) NULL,
    version INT NOT NULL DEFAULT 0,
    FOREIGN KEY (user_id) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
