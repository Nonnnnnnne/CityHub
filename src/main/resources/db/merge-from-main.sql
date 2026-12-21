-- 停写、排空旧消息并备份；查询返回行时先人工核对。
SELECT user_id,voucher_id,COUNT(*) FROM tb_voucher_order WHERE status NOT IN (4,6) GROUP BY user_id,voucher_id HAVING COUNT(*) > 1;
ALTER TABLE tb_voucher_order DROP INDEX uk_voucher_order_active, DROP COLUMN active_voucher_id,
 ADD active_flag TINYINT GENERATED ALWAYS AS (CASE WHEN status IN (4,6) THEN NULL ELSE 1 END) STORED,
 ADD UNIQUE KEY uk_user_voucher_active(user_id,voucher_id,active_flag),
 ADD KEY ix_order_timeout(status,create_time);
CREATE TABLE tb_seckill_request (
 order_id BIGINT PRIMARY KEY, user_id BIGINT UNSIGNED NOT NULL, voucher_id BIGINT UNSIGNED NOT NULL,
 state VARCHAR(16) NOT NULL, next_attempt DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 attempts INT NOT NULL DEFAULT 0, last_error VARCHAR(512),
 KEY ix_request_scan (state,next_attempt), KEY ix_request_audit(voucher_id,state)
) ENGINE=InnoDB;

CREATE TABLE tb_stock_compensation (
 order_id BIGINT PRIMARY KEY, voucher_id BIGINT UNSIGNED NOT NULL, user_id BIGINT UNSIGNED NOT NULL,
 compensation_type VARCHAR(16) NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 retry_count INT NOT NULL DEFAULT 0, next_retry_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 last_error VARCHAR(512), create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 KEY ix_comp_scan(status,next_retry_time), KEY ix_comp_audit(voucher_id,status)
) ENGINE=InnoDB;
