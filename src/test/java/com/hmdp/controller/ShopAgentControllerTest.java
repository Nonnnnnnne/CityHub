package com.hmdp.controller;

import com.hmdp.agent.shop.api.ShopSearchResult;
import com.hmdp.agent.shop.api.ShopSearchTool;
import com.hmdp.agent.shop.api.ShopSummary;
import com.hmdp.agent.shop.api.VoucherLookupResult;
import com.hmdp.agent.shop.api.VoucherLookupTool;
import com.hmdp.agent.shop.api.VoucherOffer;
import com.hmdp.dto.Result;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ShopAgentControllerTest {
    private final ShopSearchTool shops = mock(ShopSearchTool.class);
    private final VoucherLookupTool vouchers = mock(VoucherLookupTool.class);
    private final ShopAgentController agent = new ShopAgentController(shops, vouchers);

    private Result ask(String message) {
        ShopAgentController.Prompt prompt = new ShopAgentController.Prompt();
        prompt.setMessage(message);
        return agent.run(prompt);
    }

    @Test
    void triesNextShopThenStopsAtBestSaving() {
        when(shops.search(any())).thenReturn(new ShopSearchResult(Arrays.asList(
                new ShopSummary(1L, "第一家", "地址", 100L, 48, "10:00-22:00"),
                new ShopSummary(2L, "103茶餐厅", "地址", 100L, 47, "10:00-22:00"),
                new ShopSummary(3L, "第三家", "地址", 100L, 46, "10:00-22:00")), null));
        VoucherOffer best = new VoucherOffer(10L, 2L, "立减券", "", "", 3000L, 5000L,
                0, null, null, null, 2000L);
        when(vouchers.list(any())).thenReturn(new VoucherLookupResult(Collections.emptyList(), null),
                new VoucherLookupResult(Arrays.asList(best), null));

        ShopAgentController.Answer answer = (ShopAgentController.Answer)
                ask("找茶餐厅，人均100元，有券吗？").getData();

        assertEquals(best, answer.getVoucher());
        assertEquals(Arrays.asList("searchShops", "listVouchers(1)", "listVouchers(2)"), answer.getSteps());
        verify(vouchers, times(2)).list(any());
    }

    @Test
    void skipsVoucherLookupForSimpleSearch() {
        when(shops.search(any())).thenReturn(new ShopSearchResult(Collections.singletonList(
                new ShopSummary(1L, "103茶餐厅", "地址", 100L, 45, "10:00-22:00")), null));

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
        when(shops.search(any())).thenReturn(new ShopSearchResult(Collections.emptyList(), null));

        assertNull(((ShopAgentController.Answer) ask("找茶餐厅有券吗").getData()).getShop());
        verifyNoInteractions(vouchers);
    }

    @Test
    void ignoresVouchersWithoutPositiveSavingsLikeTheBaseline() {
        when(shops.search(any())).thenReturn(new ShopSearchResult(Collections.singletonList(
                new ShopSummary(1L, "103茶餐厅", "地址", 100L, 45, "10:00-22:00")), null));
        VoucherOffer noSavings = new VoucherOffer(10L, 1L, "无优惠券", "", "", 5000L, 5000L,
                0, null, null, null, 0L);
        when(vouchers.list(any())).thenReturn(new VoucherLookupResult(Collections.singletonList(noSavings), null));

        ShopAgentController.Answer answer = (ShopAgentController.Answer)
                ask("找茶餐厅有券吗").getData();

        assertNull(answer.getVoucher());
        assertEquals("查了评分靠前的 1 家店，暂未找到符合条件的券。", answer.getAnswer());
    }
}
