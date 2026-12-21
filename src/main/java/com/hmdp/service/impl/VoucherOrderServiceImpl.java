package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.service.SeckillRecovery;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Value;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.utils.RedisIdWorker;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;


@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    private static final int UNPAID = 1, PAID = 2, CANCELLED = 4;

    @Resource private ISeckillVoucherService seckillVoucherService;
    @Resource private RedisIdWorker redisIdWorker;
    @Resource private SeckillRecovery recovery;
    @Value("${seckill.timeout-seconds}") private int timeout;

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
    public VoucherOrder findOwnedOrder(Long orderId, Long userId) {
        return lambdaQuery()
                .eq(VoucherOrder::getId, orderId)
                .eq(VoucherOrder::getUserId, userId)
                .one();
    }

    @Override
    @Transactional
    public void createVoucherOrder(VoucherOrder order) {
        Map<String,Object> request = recovery.lock(order.getId());
        if (!request.get("user_id").toString().equals(order.getUserId().toString())
                || !request.get("voucher_id").toString().equals(order.getVoucherId().toString())) {
            throw new IllegalStateException("订单消息与预扣记录不符: " + order.getId());
        }
        if (!"READY".equals(request.get("state"))) return;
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
                    .ne(VoucherOrder::getStatus,CANCELLED).last("FOR UPDATE").one() == null) throw conflict;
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
        recovery.finish(order.getId(),"CREATED");
    }

    @Override
    @Transactional
    public boolean payCallback(Long orderId, Long userId) {
        return update()
                .eq("id", orderId)
                .eq("user_id", userId)
                .eq("status", UNPAID)
                .apply("create_time > TIMESTAMPADD(SECOND,{0},NOW())",-timeout)
                .set("status", PAID)
                .set("pay_time", LocalDateTime.now())
                .update();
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
                .eq("status", UNPAID)
                .apply("create_time <= TIMESTAMPADD(SECOND,{0},NOW())",-timeout)
                .set("status", CANCELLED)
                .update();
        if (!closed) {
            return false;
        }
        boolean released = seckillVoucherService.update()
                .setSql("stock = stock + 1")
                .eq("voucher_id", order.getVoucherId())
                .update();
        if (!released) {
            throw new IllegalStateException("关单后恢复数据库库存失败: " + orderId);
        }
        recovery.enqueue(order,"TIMEOUT");
        return true;
    }
}
