package com.hmdp.service;

import cn.hutool.json.JSONUtil;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.client.producer.SendStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class SeckillRecovery {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final TransactionTemplate tx;
    private final RocketMQTemplate mq;
    private final OrderEventRecorder events;
    @Value("${seckill.retry-seconds}") private int retrySeconds;
    @Value("${seckill.max-attempts}") private int maxAttempts;
    @Value("${seckill.batch-size}") private int batch;

    private static final DefaultRedisScript<Long> RESERVE = script("seckill.lua");
    private static final DefaultRedisScript<Long> COMPENSATE = script("seckill_compensate.lua");
    public static final int RESERVED = 0, EMPTY = 1, DUPLICATE = 2, INACTIVE = 3, INVALID = -1;
    private static final int ALREADY_COMPENSATED = 1;

    private static DefaultRedisScript<Long> script(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(Long.class);
        return script;
    }

    private List<String> keys(long voucher) {
        return Arrays.asList(RedisConstants.seckillStock(voucher), RedisConstants.seckillOwners(voucher),
                RedisConstants.seckillCompensated(voucher));
    }

    public void record(VoucherOrder o) {
        db.update("INSERT INTO tb_seckill_request(order_id,user_id,voucher_id,state) VALUES(?,?,?,'NEW')",
                o.getId(), o.getUserId(), o.getVoucherId());
    }

    public Map<String,Object> lock(long id) {
        return db.queryForMap("SELECT * FROM tb_seckill_request WHERE order_id=? FOR UPDATE", id);
    }

    // 请求记录先提交。若 Lua 成功后进程退出，同一个订单号可重入 Lua 并继续投递。
    public int reserve(long id) {
        return tx.execute(s -> {
            Map<String,Object> row = lock(id);
            if (!"NEW".equals(row.get("state"))) {
                return "REJECTED".equals(row.get("state")) ? Integer.parseInt(row.get("last_error").toString()) : RESERVED;
            }
            long voucher = number(row,"voucher_id");
            List<Map<String,Object>> windows = db.queryForList("SELECT UNIX_TIMESTAMP(begin_time) starts, UNIX_TIMESTAMP(end_time) ends FROM tb_seckill_voucher WHERE voucher_id=?", voucher);
            String starts = windows.isEmpty() ? "0" : windows.get(0).get("starts").toString();
            String ends = windows.isEmpty() ? "0" : windows.get(0).get("ends").toString();
            Long result = redis.execute(RESERVE, keys(voucher).subList(0,2), row.get("user_id").toString(),
                    Long.toString(id), starts, ends);
            if (result == null) throw new IllegalStateException("Redis 未返回预扣结果");
            db.update("UPDATE tb_seckill_request SET state=?,last_error=? WHERE order_id=?",
                    result == RESERVED ? "READY" : "REJECTED", result.toString(), id);
            if (result == RESERVED) {
                db.update("INSERT INTO tb_seckill_order_intake(id,user_id,voucher_id,state) VALUES(?,?,?,'ACCEPTED')",
                        id,row.get("user_id"),voucher);
                events.record(id,"ORDER_ACCEPTED","已受理，等待投递");
            }
            return result.intValue();
        });
    }

    private static long number(Map<String,Object> row,String key) {
        return ((Number)row.get(key)).longValue();
    }

    public void enqueue(VoucherOrder order,String type) {
        db.update("INSERT INTO tb_stock_compensation(order_id,voucher_id,user_id,compensation_type) VALUES(?,?,?,?)",
                order.getId(), order.getVoucherId(), order.getUserId(), type);
        db.update("UPDATE tb_seckill_order_intake SET state='RELEASE_PENDING' WHERE id=?",order.getId());
    }

    @Value("${seckill.manual-retry-seconds:3600}") private int manualRetrySeconds;

    public void openManualRetryWindow(long id) {
        db.update("UPDATE tb_seckill_request SET next_attempt=TIMESTAMPADD(SECOND,?,NOW()) WHERE order_id=?",manualRetrySeconds,id);
        events.record(id,"ORDER_DEAD_LETTER","等待管理员用原订单号重试");
    }

    public boolean awaitingManualRetry(long id) {
        return db.queryForObject("SELECT state='DEAD_LETTER' FROM tb_seckill_order_intake WHERE id=?",Boolean.class,id);
    }

    public void finish(long id,String state) {
        db.update("UPDATE tb_seckill_request SET state=? WHERE order_id=?",state,id);
        if ("CREATED".equals(state))
            db.update("UPDATE tb_seckill_order_intake SET state='CREATED',last_error=NULL,consume_failures=0 WHERE id=?",id);
    }

    // 消费者和投递恢复共用同一行锁。终止投递和登记补偿一起提交，迟到消息只能看到终态。
    public void dispatch(long id) {
        tx.executeWithoutResult(s -> {
            Map<String,Object> r = lock(id);
            if (!"READY".equals(r.get("state")) || !due(id)) return;
            VoucherOrder order = new VoucherOrder().setId(id).setUserId(number(r,"user_id")).setVoucherId(number(r,"voucher_id"));
            int attempts = (int)number(r,"attempts");
            if (attempts >= maxAttempts) {
                finish(id,"ABORTED");
                enqueue(order,"PREORDER");
                log.error("投递超限 orderId={} userId={} voucherId={}",id,order.getUserId(),order.getVoucherId());
                return;
            }
            // 人工处理窗口内暂停自动投递；到期仍未处理则安全终止并释放预扣。
            String intake = db.queryForObject("SELECT state FROM tb_seckill_order_intake WHERE id=?",String.class,id);
            if ("DEAD_LETTER".equals(intake)) {
                finish(id,"ABORTED");
                enqueue(order,"PREORDER");
                return;
            }
            String error = null;
            try {
                SendStatus status = mq.syncSend("seckill-order-topic",JSONUtil.toJsonStr(order)).getSendStatus();
                if (status != SendStatus.SEND_OK) error = status.name();
            } catch (RuntimeException ex) {
                error = reason(ex);
            }
            db.update("UPDATE tb_seckill_request SET attempts=attempts+1,next_attempt=TIMESTAMPADD(SECOND,?,NOW()),last_error=? WHERE order_id=?",
                    delay(attempts),error,id);
            if (error == null) {
                db.update("UPDATE tb_seckill_order_intake SET state='PUBLISHED', last_error=NULL WHERE id=?",id);
                events.record(id,"ORDER_PUBLISHED","订单消息已投递至 RocketMQ");
            } else {
                db.update("UPDATE tb_seckill_order_intake SET state=IF(retry_count+1>=5,'DEAD_LETTER','RETRY_PENDING'),retry_count=retry_count+1,last_error=? WHERE id=?",error,id);
                if (awaitingManualRetry(id)) openManualRetryWindow(id);
            }
        });
    }

    private boolean due(long id) {
        return db.queryForObject("SELECT next_attempt<=NOW() FROM tb_seckill_request WHERE order_id=?",Boolean.class,id);
    }

    private long delay(int attempts) {
        return (long)retrySeconds << Math.min(attempts,6);
    }

    private String reason(RuntimeException ex) {
        String message = ex.toString();
        return message.substring(0, Math.min(512,message.length()));
    }

    public void recoverRequests() {
        for (long id : db.queryForList("SELECT order_id FROM tb_seckill_request WHERE state IN ('NEW','READY') AND next_attempt<=NOW() ORDER BY next_attempt,order_id LIMIT ?",Long.class,batch)) {
            try {
                reserve(id);
                dispatch(id);
            } catch (RuntimeException ex) {
                db.update("UPDATE tb_seckill_request SET next_attempt=TIMESTAMPADD(SECOND,?,NOW()),last_error=? WHERE order_id=? AND state IN ('NEW','READY')",retrySeconds,reason(ex),id);
                log.error("预扣恢复失败 orderId={}",id,ex);
            }
        }
    }

    public void recoverStock() {
        for (long id : db.queryForList("SELECT order_id FROM tb_stock_compensation WHERE status='PENDING' AND next_retry_time<=NOW() ORDER BY next_retry_time,order_id LIMIT ?",Long.class,batch)) {
            tx.executeWithoutResult(s -> compensate(id));
        }
    }

    // 事务期间持有任务行锁，连接断开会释放锁。Redis 已成功时重放由订单号去重。
    private void compensate(long id) {
        List<Map<String,Object>> rows = db.queryForList("SELECT * FROM tb_stock_compensation WHERE order_id=? AND status='PENDING' AND next_retry_time<=NOW() FOR UPDATE",id);
        if (rows.isEmpty()) return;
        Map<String,Object> row = rows.get(0);
        int attempt = (int)number(row,"retry_count")+1;
        Long result = null;
        String error = "Redis 资格、库存或幂等标记异常";
        try {
            result = redis.execute(COMPENSATE, keys(number(row,"voucher_id")),row.get("user_id").toString(),Long.toString(id));
        } catch (RuntimeException ex) {
            error = reason(ex);
        }
        if (result != null && (result == RESERVED || result == ALREADY_COMPENSATED)) {
            db.update("UPDATE tb_stock_compensation SET status='DONE',last_error=NULL WHERE order_id=?",id);
            db.update("UPDATE tb_seckill_order_intake SET state='RELEASED',redis_released=1,last_error=NULL WHERE id=?",id);
            events.record(id,"STOCK_RELEASED","Redis 可售名额已归还");
            return;
        }
        db.update("UPDATE tb_stock_compensation SET status=?,retry_count=?,last_error=?,next_retry_time=TIMESTAMPADD(SECOND,?,NOW()) WHERE order_id=?",
                attempt >= maxAttempts ? "ERROR" : "PENDING",attempt,error,delay(attempt-1),id);
        log.error("补偿失败 orderId={} userId={} voucherId={} attempt={} reason={}",id,row.get("user_id"),row.get("voucher_id"),attempt,error);
    }
}
