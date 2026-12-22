package com.hmdp.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SeckillOrderReliabilityService {
    private final SeckillRecovery recovery;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final OrderEventRecorder events;

    // 与创建订单及终止投递争用同一请求行锁，旧消息不能把终态改回死信。
    public void recordConsumeFailure(Long id, Throwable error) {
        tx.executeWithoutResult(s -> {
            if (!"READY".equals(recovery.lock(id).get("state"))) return;
            String reason = error.toString();
            db.update("UPDATE tb_seckill_order_intake SET consume_failures=consume_failures+1,last_error=? WHERE id=?",
                    reason.substring(0,Math.min(512,reason.length())), id);
            if (db.update("UPDATE tb_seckill_order_intake SET state='DEAD_LETTER' WHERE id=? AND consume_failures>=5 AND state<>'DEAD_LETTER'",id)>0)
                recovery.openManualRetryWindow(id);
        });
    }

    public String manualRetryDeadLetter(Long id) {
        String result = tx.execute(s -> {
            List<String> requests = db.queryForList("SELECT state FROM tb_seckill_request WHERE order_id=? FOR UPDATE",String.class,id);
            if (requests.isEmpty()) return "NOT_FOUND";
            if ("CREATED".equals(requests.get(0))) return "ALREADY_CREATED";
            if (!"READY".equals(requests.get(0))) return "NOT_DEAD_LETTER";
            int changed = db.update("UPDATE tb_seckill_order_intake SET state='RETRY_PENDING',retry_count=0,consume_failures=0,last_error=NULL WHERE id=? AND state='DEAD_LETTER'",id);
            if (changed==0) return "NOT_DEAD_LETTER";
            db.update("UPDATE tb_seckill_request SET attempts=0,next_attempt=NOW(),last_error=NULL WHERE order_id=?",id);
            events.record(id,"ORDER_MANUAL_RETRY","管理员重试原订单");
            return "RETRY_PENDING";
        });
        if ("RETRY_PENDING".equals(result)) {
            recovery.dispatch(id);
            return db.queryForObject("SELECT state FROM tb_seckill_order_intake WHERE id=?",String.class,id);
        }
        return result;
    }
}
