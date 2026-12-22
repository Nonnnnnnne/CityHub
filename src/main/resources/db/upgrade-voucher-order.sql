-- 历史版本脚本。升级至当前版本请使用 migrate-seckill.sql 和迁移说明，不要在新结构上执行本脚本。
-- 先单独执行 SELECT。如果返回行，核对历史重复记录后再执行 ALTER。
SELECT user_id, voucher_id, COUNT(*) AS order_count
FROM tb_voucher_order
GROUP BY user_id, voucher_id
HAVING COUNT(*) > 1;

ALTER TABLE tb_voucher_order
    ADD UNIQUE KEY uk_voucher_order_user_voucher (user_id, voucher_id);
