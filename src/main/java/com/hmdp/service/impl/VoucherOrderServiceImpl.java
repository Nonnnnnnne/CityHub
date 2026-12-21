package com.hmdp.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.OrderCenterItem;
import com.hmdp.dto.OrderTimelineItem;
import com.hmdp.dto.PageDTO;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillOrderIntake;
import com.hmdp.entity.SeckillStockLedger;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.entity.VoucherOrderEvent;
import com.hmdp.mapper.OrderCenterMapper;
import com.hmdp.mapper.SeckillStockLedgerMapper;
import com.hmdp.mapper.VoucherOrderEventMapper;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.service.OrderEventRecorder;
import com.hmdp.service.SeckillRecovery;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Value;
import java.util.Map;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder>
        implements IVoucherOrderService {

    private static final int UNPAID = 1, PAID = 2, CANCELLED = 4;

    @Resource private ISeckillVoucherService seckillVoucherService;
    @Resource private RedisIdWorker redisIdWorker;
    @Resource private SeckillRecovery recovery;
    @Value("${seckill.timeout-seconds}") private int timeout;

    @Resource
    private OrderEventRecorder eventRecorder;
    @Resource
    private SeckillStockLedgerMapper stockLedgerMapper;
    @Resource
    private OrderCenterMapper orderCenterMapper;
    @Resource
    private VoucherOrderEventMapper orderEventMapper;

    @Override
    public Result seckillVoucher(Long voucherId) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        long id = redisIdWorker.nextId("order");
        VoucherOrder order = new VoucherOrder().setId(id).setUserId(UserHolder.getUser().getId()).setVoucherId(voucherId);
        recovery.record(order);
        int result;
        try {
            result = recovery.reserve(id);
            if (result == SeckillRecovery.RESERVED) recovery.dispatch(id);
        } catch (RuntimeException uncertain) {
            // 受理意图已提交，连接中断时返回原订单号供查询，扫描器会接手。
            log.warn("等待恢复 orderId={} userId={} voucherId={}", id,order.getUserId(),voucherId,uncertain);
            return Result.ok(Long.toString(id));
        }
        switch (result) {
            case SeckillRecovery.RESERVED:
                return Result.ok(Long.toString(id));
            case SeckillRecovery.EMPTY: return Result.fail("库存不足");
            case SeckillRecovery.DUPLICATE: return Result.fail("不能重复下单");
            case SeckillRecovery.INACTIVE: return Result.fail("活动尚未开始或已结束");
            default: return Result.fail("活动库存未就绪");
        }
    }

    @Override
    @Transactional
    public void createVoucherOrder(VoucherOrder order) {
        Map<String,Object> request = recovery.lock(order.getId());
        if (!request.get("user_id").toString().equals(order.getUserId().toString())
                || !request.get("voucher_id").toString().equals(order.getVoucherId().toString())) {
            throw new IllegalStateException("订单消息与预扣记录不符: " + order.getId());
        }
        if (!"READY".equals(request.get("state")) || recovery.awaitingManualRetry(order.getId())) return;
        VoucherOrder existing = getById(order.getId());
        if (existing != null) {
            if (!existing.getUserId().equals(order.getUserId())
                    || !existing.getVoucherId().equals(order.getVoucherId())) {
                throw new IllegalStateException("订单号对应的用户或优惠券不一致: " + order.getId());
            }
            recovery.finish(order.getId(),"CREATED");
            return;
        }

        // 主键和用户-优惠券唯一索引兜底。同一订单并发投递时，失败的一方由 MQ 重试。
        try {
            if (!save(new VoucherOrder().setId(order.getId()).setUserId(order.getUserId()).setVoucherId(order.getVoucherId()))) {
                throw new IllegalStateException("订单入库失败: " + order.getId());
            }
        } catch (DuplicateKeyException conflict) {
            if (lambdaQuery().eq(VoucherOrder::getUserId,order.getUserId()).eq(VoucherOrder::getVoucherId,order.getVoucherId())
                    .notIn(VoucherOrder::getStatus,CANCELLED,6).last("FOR UPDATE").one() == null) throw conflict;
            recovery.finish(order.getId(),"ABORTED");
            recovery.enqueue(order,"PREORDER");
            return;
        }
        boolean deducted = seckillVoucherService.update()
                .setSql("stock = stock - 1")
                .eq("voucher_id", order.getVoucherId())
                .gt("stock", 0)
                .update();
        if (!deducted) {
            throw new IllegalStateException("数据库库存扣减失败: " + order.getVoucherId());
        }
        int balance = seckillVoucherService.getById(order.getVoucherId()).getStock();
        stockLedgerMapper.insert(new SeckillStockLedger()
                .setVoucherId(order.getVoucherId())
                .setOrderId(order.getId())
                .setChangeType("ORDER_DEDUCT")
                .setStockDelta(-1)
                .setBalanceAfter(balance)
                .setCreateTime(LocalDateTime.now()));
        recovery.finish(order.getId(),"CREATED");
        eventRecorder.record(order.getId(), "ORDER_CREATED", "订单已落库，数据库库存已扣减");
    }

    @Override
    public VoucherOrder findOwnedOrder(Long orderId, Long userId) {
        return lambdaQuery()
                .eq(VoucherOrder::getId, orderId)
                .eq(VoucherOrder::getUserId, userId)
                .one();
    }

    @Override
    public OrderCenterItem findOwnedOrderView(Long orderId, Long userId) {
        return orderCenterMapper.selectOwnedOrder(orderId, userId);
    }

    @Override
    public PageDTO<OrderCenterItem> listOwnedOrders(Long userId, Integer status, String state,
                                                   Long current, Long size) {
        long safeCurrent = current == null || current < 1 ? 1 : current;
        long safeSize = size == null || size < 1 ? 10 : Math.min(size, 50);
        String normalizedState = state == null || state.trim().isEmpty()
                ? null : state.trim().toUpperCase();
        int offset = Math.toIntExact((safeCurrent - 1) * safeSize);
        long total = orderCenterMapper.countOwnedPage(userId, status, normalizedState);
        List<OrderCenterItem> records = orderCenterMapper.selectOwnedPage(
                userId, status, normalizedState, offset, (int) safeSize);
        return new PageDTO<>(records, total, safeCurrent, safeSize,
                safeCurrent * safeSize < total);
    }

    @Override
    public List<OrderTimelineItem> findOwnedTimeline(Long orderId) {
        List<VoucherOrderEvent> events = orderEventMapper.selectList(
                Wrappers.<VoucherOrderEvent>lambdaQuery()
                        .eq(VoucherOrderEvent::getOrderId, orderId)
                        .orderByAsc(VoucherOrderEvent::getCreateTime)
                        .orderByAsc(VoucherOrderEvent::getId));
        return events.stream()
                .map(event -> new OrderTimelineItem(
                        orderId.toString(), event.getEventType(), event.getDescription(), event.getCreateTime()))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public boolean payCallback(Long orderId, Long userId) {
        boolean updated = update()
                .eq("id", orderId)
                .eq("user_id", userId)
                .eq("status", 1)
                .apply("create_time > TIMESTAMPADD(SECOND,{0},NOW())",-timeout)
                .set("status", PAID)
                .set("pay_time", LocalDateTime.now())
                .update();
        if (updated) {
            eventRecorder.record(orderId, "ORDER_PAID", "模拟支付成功");
        }
        return updated;
    }

    @Override
    @Transactional
    public boolean cancelOwnedOrder(Long orderId, Long userId) {
        VoucherOrder order = getById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            return false;
        }
        boolean closed = update()
                .eq("id", orderId)
                .eq("user_id", userId)
                .eq("status", 1)
                .set("status", 4)
                .update();
        if (!closed) {
            return false;
        }
        finishAndReturnStock(order, "CANCEL_RETURN", "ORDER_CANCELED", "用户主动取消待支付订单");
        return true;
    }

    @Override
    @Transactional
    public boolean refundPaidOrder(Long orderId, Long userId) {
        VoucherOrder order = getById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            return false;
        }
        boolean refunded = update()
                .eq("id", orderId)
                .eq("user_id", userId)
                .eq("status", 2)
                .set("status", 6)
                .set("refund_time", LocalDateTime.now())
                .update();
        if (!refunded) {
            return false;
        }
        finishAndReturnStock(order, "REFUND_RETURN", "ORDER_REFUNDED", "模拟退款成功，订单名额已释放");
        return true;
    }

    @Override
    @Transactional
    public boolean closeTimeoutOrder(Long orderId) {
        VoucherOrder order = getById(orderId);
        if (order == null) {
            return false;
        }
        boolean closed = update()
                .eq("id", orderId)
                .eq("status", 1)
                .apply("create_time <= TIMESTAMPADD(SECOND,{0},NOW())",-timeout)
                .set("status", CANCELLED)
                .update();
        if (!closed) {
            return false;
        }
        finishAndReturnStock(order, "TIMEOUT_RETURN", "ORDER_TIMEOUT_CLOSED", "待支付超时，系统自动关闭订单");
        return true;
    }

    private void finishAndReturnStock(VoucherOrder order, String changeType,
                                      String eventType, String description) {
        boolean restored = seckillVoucherService.update()
                .setSql("stock = stock + 1")
                .eq("voucher_id", order.getVoucherId())
                .update();
        if (!restored) {
            throw new IllegalStateException("订单结束后恢复数据库库存失败: " + order.getId());
        }
        int balance = seckillVoucherService.getById(order.getVoucherId()).getStock();
        stockLedgerMapper.insert(new SeckillStockLedger()
                .setVoucherId(order.getVoucherId())
                .setOrderId(order.getId())
                .setChangeType(changeType)
                .setStockDelta(1)
                .setBalanceAfter(balance)
                .setCreateTime(LocalDateTime.now()));
        recovery.enqueue(order, changeType);
        eventRecorder.record(order.getId(), eventType, description);
    }
}
