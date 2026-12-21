package com.hmdp.service;

import com.hmdp.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
@EnableScheduling
@Slf4j
@RequiredArgsConstructor
public class SeckillScheduler {
    private final SeckillRecovery recovery;
    private final IVoucherOrderService orders;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    @Value("${seckill.timeout-seconds}") private int timeout;
    @Value("${seckill.batch-size}") private int batch;
    private long cursor;

    @Scheduled(fixedDelayString="${seckill.scan-ms}")
    public void deliver() { recovery.recoverRequests(); }

    @Scheduled(fixedDelayString="${seckill.scan-ms}")
    public void compensate() { recovery.recoverStock(); }

    @Scheduled(fixedDelayString="${seckill.scan-ms}")
    public void closeExpired() {
        for (long id : db.queryForList("SELECT id FROM tb_voucher_order WHERE status=1 AND create_time<=TIMESTAMPADD(SECOND,?,NOW()) ORDER BY create_time,id LIMIT ?",Long.class,-timeout,batch)) {
            try { orders.closeTimeoutOrder(id); }
            catch (RuntimeException error) { log.error("扫描关单失败 orderId={}",id,error); }
        }
    }

    // 两端没有共同快照。NEW、未确认的 Redis 补偿均可能跨越读取窗口，只记录观测值。
    @Scheduled(fixedDelayString="${seckill.audit-ms}")
    public void audit() {
        java.util.List<Map<String,Object>> rows = db.queryForList(
                "SELECT v.voucher_id,v.stock,(SELECT COUNT(*) FROM tb_seckill_request r WHERE r.voucher_id=v.voucher_id AND state='READY') ready_count," +
                "(SELECT COUNT(*) FROM tb_stock_compensation c WHERE c.voucher_id=v.voucher_id AND status<>'DONE') pending_count " +
                "FROM tb_seckill_voucher v WHERE v.voucher_id>? ORDER BY v.voucher_id LIMIT ?",cursor,batch);
        for (Map<String,Object> r : rows) {
            cursor = ((Number)r.get("voucher_id")).longValue();
            String observed = redis.opsForValue().get(RedisConstants.seckillStock(cursor));
            long estimate = ((Number)r.get("stock")).longValue() - ((Number)r.get("ready_count")).longValue() - ((Number)r.get("pending_count")).longValue();
            if (!Long.toString(estimate).equals(observed))
                log.warn("库存需复核 voucherId={} redis={} mysql及在途任务={}",cursor,observed,r);
        }
        if (rows.size()<batch) cursor=0;
    }
}
