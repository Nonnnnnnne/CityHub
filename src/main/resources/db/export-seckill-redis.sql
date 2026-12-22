-- 只在停写、排空旧 MQ 并核实两端数据后执行；目标带花括号的新键须为空。
-- mysql --batch --skip-column-names 导出；核对后用 redis-cli 执行。库存最后发布。
SELECT CONCAT('HSET seckill:order:{',voucher_id,'} ',user_id,' ',id)
FROM tb_voucher_order WHERE active_flag=1 ORDER BY voucher_id,user_id;
SELECT CONCAT('SET seckill:stock:{',voucher_id,'} ',stock)
FROM tb_seckill_voucher ORDER BY voucher_id;
