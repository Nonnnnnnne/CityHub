package com.hmdp;

import com.hmdp.entity.VoucherOrder;
import com.hmdp.service.SeckillRecovery;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.service.impl.VoucherOrderServiceImpl;
import com.hmdp.service.impl.SeckillVoucherServiceImpl;
import com.hmdp.utils.RedisIdWorker;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes=SeckillConsistencyIT.Config.class, properties={
        "spring.datasource.url=jdbc:mysql://127.0.0.1:23316/cityhub_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
        "spring.datasource.username=root","spring.datasource.password=","spring.redis.port=26389",
        "spring.autoconfigure.exclude=org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration",
        "seckill.max-attempts=1"})
class SeckillConsistencyIT {
    @Configuration
    @EnableAutoConfiguration
    @MapperScan("com.hmdp.mapper")
    @Import({SeckillRecovery.class,VoucherOrderServiceImpl.class,SeckillVoucherServiceImpl.class,RedisIdWorker.class,com.hmdp.service.OrderEventRecorder.class,com.hmdp.service.SeckillOrderReliabilityService.class})
    static class Config {}
    @Autowired SeckillRecovery recovery;
    @Autowired IVoucherOrderService orders;
    @Autowired com.hmdp.service.OrderEventRecorder events;
    @Autowired com.hmdp.service.SeckillOrderReliabilityService reliability;
    @Autowired JdbcTemplate db;
    @Autowired StringRedisTemplate redis;
    @MockBean RocketMQTemplate mq;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
    static final AtomicLong seq = new AtomicLong(System.currentTimeMillis()*10000);
    long voucher;
    String stock;

    @BeforeEach void fixture() {
        voucher=seq.incrementAndGet();
        stock=com.hmdp.utils.RedisConstants.seckillStock(voucher);
        db.update("INSERT INTO tb_seckill_voucher(voucher_id,stock,begin_time,end_time) VALUES(?,100,NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 1 DAY)",voucher);
        redis.opsForValue().set(stock,"100");
    }

    VoucherOrder request(long user) {
        VoucherOrder o=new VoucherOrder().setId(seq.incrementAndGet()).setUserId(user).setVoucherId(voucher);
        recovery.record(o);
        return o;
    }

    int count(String sql,Object... args) { return db.queryForObject(sql,Integer.class,args); }

    void burst(int requests,boolean sameUser) throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(24);
        List<Callable<Integer>> calls=new ArrayList<>();
        try {
            for(int i=0;i<requests;i++) {
                final int user=sameUser?1:i+1;
                calls.add(()->{
                    VoucherOrder o=request(user);
                    if(recovery.reserve(o.getId())!=SeckillRecovery.RESERVED) return 0;
                    orders.createVoucherOrder(o);
                    return 1;
                });
            }
            int accepted=0;
            for(Future<Integer> f:pool.invokeAll(calls)) accepted+=f.get();
            int expected=sameUser?1:100;
            assertEquals(expected,accepted);
            assertEquals(expected,count("SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id=?",voucher));
            assertEquals(100-expected,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
            assertEquals(String.valueOf(100-expected),redis.opsForValue().get(stock));
        } finally { pool.shutdownNow(); }
    }

    @Test void thousandUsers() throws Exception { burst(1000,false); }
    @Test void oneUser() throws Exception { burst(100,true); }

    VoucherOrder create(long user) {
        VoucherOrder o=request(user);
        assertEquals(0,recovery.reserve(o.getId()));
        orders.createVoucherOrder(o);
        orders.createVoucherOrder(o);
        return o;
    }

    void expire(VoucherOrder o) {
        db.update("UPDATE tb_voucher_order SET create_time=NOW()-INTERVAL 1 HOUR WHERE id=?",o.getId());
    }

    @Test void closeRecoverAndRepurchase() {
        VoucherOrder first=create(1);
        assertFalse(orders.closeTimeoutOrder(first.getId()));
        expire(first);
        assertTrue(orders.closeTimeoutOrder(first.getId()));
        assertFalse(orders.closeTimeoutOrder(first.getId()));
        assertFalse(orders.payCallback(first.getId(),1L));
        assertEquals(100,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
        // Redis 键丢失时不得盲目加库存。恢复键后从数据库的待办继续执行。
        redis.delete(stock);
        recovery.recoverStock();
        assertEquals(1,count("SELECT retry_count FROM tb_stock_compensation WHERE order_id=?",first.getId()));
        redis.opsForValue().set(stock,"99");
        db.update("UPDATE tb_stock_compensation SET status='PENDING',next_retry_time=NOW() WHERE order_id=?",first.getId());
        recovery.recoverStock();
        assertEquals("100",redis.opsForValue().get(stock));
        VoucherOrder second=create(1);
        // 模拟 Redis 成功、任务确认丢失后重启扫描。
        db.update("UPDATE tb_stock_compensation SET status='PENDING' WHERE order_id=?",first.getId());
        recovery.recoverStock();
        assertEquals("99",redis.opsForValue().get(stock));
        assertEquals(second.getId().toString(),redis.opsForHash().get(com.hmdp.utils.RedisConstants.seckillOwners(voucher),"1"));
        assertThrows(DuplicateKeyException.class,()->db.update("INSERT INTO tb_voucher_order(id,user_id,voucher_id) VALUES(?,1,?)",seq.incrementAndGet(),voucher));
        expire(second);
        assertTrue(orders.closeTimeoutOrder(second.getId()));
        assertEquals(2,count("SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id=? AND active_flag IS NULL",voucher));
        recovery.recoverStock();
    }

    @Test void paidOrderSurvivesClose() {
        VoucherOrder o=create(2);
        assertTrue(orders.payCallback(o.getId(),2L));
        expire(o);
        assertFalse(orders.closeTimeoutOrder(o.getId()));
    }

    @Test void concurrentTransitions() throws Exception {
        VoucherOrder o=create(3);
        expire(o);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        CountDownLatch gate=new CountDownLatch(1);
        try {
            Future<Boolean> pay=pool.submit(()->{gate.await();return orders.payCallback(o.getId(),3L);});
            Future<Boolean> close=pool.submit(()->{gate.await();return orders.closeTimeoutOrder(o.getId());});
            gate.countDown();
            assertNotEquals(pay.get(),close.get());
        } finally { pool.shutdownNow(); }
        recovery.recoverStock();
    }

    @Test void unknownDeliveryAndLateMessage() {
        VoucherOrder o=request(4);
        recovery.reserve(o.getId());
        when(mq.syncSend(anyString(),any(Object.class))).thenThrow(new IllegalStateException("unknown delivery"));
        recovery.dispatch(o.getId());
        assertEquals("99",redis.opsForValue().get(stock));
        db.update("UPDATE tb_seckill_request SET next_attempt=NOW() WHERE order_id=?",o.getId());
        recovery.recoverRequests();
        orders.createVoucherOrder(o);
        assertNull(orders.getById(o.getId()));
        recovery.recoverStock();
        assertEquals("100",redis.opsForValue().get(stock));
        assertEquals(100,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
    }

    @Test void lostSendAcknowledgmentCanStillCreateOrder() {
        VoucherOrder o=request(5);
        assertEquals(0,recovery.reserve(o.getId()));
        when(mq.syncSend(anyString(),any(Object.class))).thenThrow(new IllegalStateException("lost ACK"));
        recovery.dispatch(o.getId());
        orders.createVoucherOrder(o);
        recovery.recoverRequests();
        orders.createVoucherOrder(o);
        assertEquals(99,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
        assertEquals(0,count("SELECT COUNT(*) FROM tb_stock_compensation WHERE order_id=?",o.getId()));
    }

    @Test void databaseShortageRollsBackOrder() {
        VoucherOrder o=request(6);
        recovery.reserve(o.getId());
        db.update("UPDATE tb_seckill_voucher SET stock=0 WHERE voucher_id=?",voucher);
        assertThrows(IllegalStateException.class,()->orders.createVoucherOrder(o));
        assertNull(orders.getById(o.getId()));
        db.update("UPDATE tb_seckill_request SET attempts=1 WHERE order_id=?",o.getId());
        recovery.dispatch(o.getId());
        recovery.recoverStock();
        assertEquals(0,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
    }

    @Test void unavailableRedisThenFreshWorkerRecovers() {
        VoucherOrder o=create(9);
        expire(o);
        orders.closeTimeoutOrder(o.getId());
        StringRedisTemplate offline=mock(StringRedisTemplate.class, invocation->{
            throw new org.springframework.data.redis.RedisConnectionFailureException("offline");
        });
        SeckillRecovery failedWorker=new SeckillRecovery(db,offline,transactions,mq,events);
        org.springframework.test.util.ReflectionTestUtils.setField(failedWorker,"batch",100);
        org.springframework.test.util.ReflectionTestUtils.setField(failedWorker,"maxAttempts",3);
        failedWorker.recoverStock();
        assertEquals(1,count("SELECT retry_count FROM tb_stock_compensation WHERE order_id=? AND status='PENDING'",o.getId()));
        recovery.recoverStock();
        assertEquals("100",redis.opsForValue().get(stock));
    }

    @Test void expiredVoucherAndWrongTypeFailBeforeWriting() {
        VoucherOrder o=request(12);
        db.update("UPDATE tb_seckill_voucher SET end_time=NOW()-INTERVAL 1 SECOND WHERE voucher_id=?",voucher);
        assertEquals(SeckillRecovery.INACTIVE,recovery.reserve(o.getId()));
        db.update("UPDATE tb_seckill_voucher SET end_time=NOW()+INTERVAL 1 DAY WHERE voucher_id=?",voucher);
        redis.opsForSet().add(com.hmdp.utils.RedisConstants.seckillOwners(voucher),"12");
        assertEquals(SeckillRecovery.INVALID,recovery.reserve(request(12).getId()));
        assertEquals("100",redis.opsForValue().get(stock));
    }

    @Test void scannerClosesWhenDelayMessageIsLost() {
        VoucherOrder o=create(7);
        db.update("UPDATE tb_voucher_order SET create_time=NOW()-INTERVAL 10 YEAR WHERE id=?",o.getId());
        com.hmdp.service.SeckillScheduler scheduler=new com.hmdp.service.SeckillScheduler(recovery,orders,db,redis);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler,"timeout",60);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler,"batch",1);
        scheduler.closeExpired();
        assertEquals(4,orders.getById(o.getId()).getStatus().intValue());
        recovery.recoverStock();
        assertEquals("100",redis.opsForValue().get(stock));
    }

    @Test void centerTimelineLedgerAndRefundRepurchase() {
        VoucherOrder o=create(31);
        assertNotNull(orders.findOwnedOrderView(o.getId(),31L));
        assertNull(orders.findOwnedOrderView(o.getId(),32L));
        assertFalse(orders.cancelOwnedOrder(o.getId(),32L));
        assertTrue(orders.payCallback(o.getId(),31L));
        assertTrue(orders.refundPaidOrder(o.getId(),31L));
        assertFalse(orders.refundPaidOrder(o.getId(),31L));
        recovery.recoverStock();
        assertEquals("RELEASED",orders.findOwnedOrderView(o.getId(),31L).getState());
        assertFalse(orders.listOwnedOrders(31L,6,"RELEASED",1L,1L).getRecords().isEmpty());
        assertEquals(2,count("SELECT COUNT(*) FROM tb_seckill_stock_ledger WHERE order_id=?",o.getId()));
        assertTrue(orders.findOwnedTimeline(o.getId()).stream().anyMatch(e->"STOCK_RELEASED".equals(e.getEventType())));
        VoucherOrder next=create(31);
        assertTrue(orders.cancelOwnedOrder(next.getId(),31L));
        recovery.recoverStock();
        assertEquals("100",redis.opsForValue().get(stock));
    }

    @Test void fifthFailureAndManualRetryKeepOriginalReservation() {
        VoucherOrder o=request(21);
        recovery.reserve(o.getId());
        for(int i=0;i<5;i++) reliability.recordConsumeFailure(o.getId(),new IllegalStateException("test"));
        assertEquals("DEAD_LETTER",orders.findOwnedOrderView(o.getId(),21L).getState());
        orders.createVoucherOrder(o);
        assertNull(orders.getById(o.getId()));
        org.apache.rocketmq.client.producer.SendResult sent=new org.apache.rocketmq.client.producer.SendResult();
        sent.setSendStatus(org.apache.rocketmq.client.producer.SendStatus.SEND_OK);
        when(mq.syncSend(anyString(),any(Object.class))).thenReturn(sent);
        assertEquals("PUBLISHED",reliability.manualRetryDeadLetter(o.getId()));
        orders.createVoucherOrder(o);
        assertEquals("CREATED",orders.findOwnedOrderView(o.getId(),21L).getState());
        assertEquals("99",redis.opsForValue().get(stock));
    }

    @Test void repeatedBrokerDeliveryUsesConfiguredDelayAndSingleLedgerEntry() {
        VoucherOrder o=request(42);
        recovery.reserve(o.getId());
        com.hmdp.listener.SeckillVoucherListener listener =
                new com.hmdp.listener.SeckillVoucherListener(orders,mq,reliability);
        org.springframework.test.util.ReflectionTestUtils.setField(listener,"delayLevel",5);
        org.apache.rocketmq.client.producer.SendResult sent=new org.apache.rocketmq.client.producer.SendResult();
        sent.setSendStatus(org.apache.rocketmq.client.producer.SendStatus.SEND_OK);
        when(mq.syncSend(eq("order-timeout-topic"),any(org.springframework.messaging.Message.class),eq(3000L),eq(5))).thenReturn(sent);
        String message=cn.hutool.json.JSONUtil.toJsonStr(o);
        listener.onMessage(message);
        listener.onMessage(message);
        assertEquals(1,count("SELECT COUNT(*) FROM tb_seckill_stock_ledger WHERE order_id=?",o.getId()));
        assertEquals(99,count("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",voucher));
    }
}
