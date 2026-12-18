package com.hmdp.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.mapper.VoucherMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopAgentControllerTest {
    private final ShopMapper shops = mock(ShopMapper.class);
    private final VoucherMapper vouchers = mock(VoucherMapper.class);
    private final ShopAgentController agent = new ShopAgentController(shops, vouchers);

    private Result ask(String message) {
        ShopAgentController.Prompt prompt = new ShopAgentController.Prompt();
        prompt.setMessage(message);
        return agent.run(prompt);
    }

    @Test
    void triesNextShopThenStopsAtBestSaving() {
        when(shops.selectList(any())).thenReturn(Arrays.asList(new Shop().setId(1L),
                new Shop().setId(2L).setName("103茶餐厅"), new Shop().setId(3L)));
        LocalDateTime now = LocalDateTime.now();
        Voucher expired = new Voucher().setType(1).setStock(1).setBeginTime(now.minusDays(2))
                .setEndTime(now.minusDays(1)).setActualValue(9000L).setPayValue(100L);
        Voucher soldOut = new Voucher().setType(1).setStock(0).setBeginTime(now.minusDays(1))
                .setEndTime(now.plusDays(1)).setActualValue(9000L).setPayValue(100L);
        when(vouchers.queryVoucherOfShop(1L)).thenReturn(Arrays.asList(expired, soldOut));
        Voucher best = new Voucher().setType(0).setActualValue(5000L).setPayValue(3000L);
        when(vouchers.queryVoucherOfShop(2L)).thenReturn(Arrays.asList(best,
                new Voucher().setType(0).setActualValue(5000L).setPayValue(4000L)));
        ShopAgentController.Answer answer = (ShopAgentController.Answer)
                ask("找茶餐厅，人均100元，有券吗？").getData();
        assertSame(best, answer.getVoucher());
        assertEquals(Arrays.asList("searchShops", "listVouchers(1)", "listVouchers(2)"), answer.getSteps());
        verify(vouchers, never()).queryVoucherOfShop(3L);
        ArgumentCaptor<QueryWrapper> query = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(shops).selectList(query.capture());
        assertTrue(query.getValue().getSqlSegment().contains("LIMIT 3"));
        assertTrue(query.getValue().getParamNameValuePairs().containsValue(100));
        assertTrue(query.getValue().getParamNameValuePairs().containsValue("%茶餐厅%"));
    }

    @Test
    void skipsVoucherLookupForSimpleSearch() {
        when(shops.selectList(any())).thenReturn(Collections.singletonList(new Shop().setName("103茶餐厅")));
        assertEquals("推荐 103茶餐厅", ((ShopAgentController.Answer) ask("103茶餐厅").getData()).getAnswer());
        verifyNoInteractions(vouchers);
    }

    @Test
    void rejectsMalformedBudgetAndWildcards() {
        assertFalse(ask("找茶餐厅预算-1").getSuccess());
        assertFalse(ask("%").getSuccess());
        assertFalse(ask(" ").getSuccess());
        verifyNoInteractions(shops, vouchers);
    }

    @Test
    void handlesEmptyResults() {
        assertNull(((ShopAgentController.Answer) ask("找茶餐厅有券吗").getData()).getShop());
        verifyNoInteractions(vouchers);
    }
}
