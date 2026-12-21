package com.hmdp.agent.shop.infrastructure;

import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MyBatisVoucherLookupToolTest {
    private final VoucherMapper mapper = mock(VoucherMapper.class);
    private final MyBatisVoucherLookupTool tool = new MyBatisVoucherLookupTool(mapper);

    @Test
    void filtersExpiredAndSoldOutSeckillVouchers() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 21, 12, 0);
        Voucher valid = new Voucher().setId(1L).setShopId(9L).setType(1).setStock(2)
                .setBeginTime(now.minusHours(1)).setEndTime(now.plusHours(1))
                .setPayValue(300L).setActualValue(500L);
        Voucher expired = new Voucher().setType(1).setStock(2)
                .setBeginTime(now.minusDays(2)).setEndTime(now.minusDays(1))
                .setPayValue(100L).setActualValue(900L);
        Voucher soldOut = new Voucher().setType(1).setStock(0)
                .setBeginTime(now.minusHours(1)).setEndTime(now.plusHours(1))
                .setPayValue(100L).setActualValue(900L);
        when(mapper.queryVoucherOfShop(9L)).thenReturn(Arrays.asList(valid, expired, soldOut));

        assertEquals(1, tool.list(new com.hmdp.agent.shop.api.VoucherLookupRequest(9L, now))
                .getVouchers().size());
        assertEquals(200L, tool.list(new com.hmdp.agent.shop.api.VoucherLookupRequest(9L, now))
                .getVouchers().get(0).getSaving());
    }

    @Test
    void convertsMapperFailureToStableToolError() {
        when(mapper.queryVoucherOfShop(9L)).thenThrow(new IllegalStateException("database unavailable"));

        assertEquals("VOUCHER_LOOKUP_FAILED", tool.list(
                new com.hmdp.agent.shop.api.VoucherLookupRequest(9L, null)).getError().getCode());
    }
}
