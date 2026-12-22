package com.hmdp.controller;

import com.hmdp.agent.shop.api.ShopSearchRequest;
import com.hmdp.agent.shop.api.ShopSearchResult;
import com.hmdp.agent.shop.api.ShopSearchTool;
import com.hmdp.agent.shop.api.ShopSummary;
import com.hmdp.agent.shop.api.VoucherLookupRequest;
import com.hmdp.agent.shop.api.VoucherLookupResult;
import com.hmdp.agent.shop.api.VoucherLookupTool;
import com.hmdp.agent.shop.api.VoucherOffer;
import com.hmdp.dto.Result;
import lombok.Data;
import lombok.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
public class ShopAgentController {
    private static final Pattern REQUEST = Pattern.compile(
            "^(?:帮我)?(?:找找|找|查查|查)?([^，,。？！?\\s%_\\\\]{1,32}?)(?:[，, ]*(?:人均|预算)(?:不超过|最多)?([0-9]{1,5})元?(?:以内)?)?"
                    + "(?:[，, ]*(有优惠券的店|有券的店|有没有优惠券|有优惠券吗|有券吗|优惠券))?[？?。]?$"
    );

    private final ShopSearchTool shops;
    private final VoucherLookupTool vouchers;

    @Autowired
    public ShopAgentController(ShopSearchTool shops, VoucherLookupTool vouchers) {
        this.shops = shops;
        this.vouchers = vouchers;
    }

    @Data
    public static class Prompt {
        private String message;
    }

    /** Stable response shape for the original rule-based endpoint. */
    @Value
    public static class Answer {
        String answer;
        ShopSummary shop;
        VoucherOffer voucher;
        List<String> steps;
    }

    @PostMapping("/agent/shop")
    public Result run(@RequestBody Prompt prompt) {
        String message = prompt == null ? null : prompt.getMessage();
        if (message == null || message.length() > 100) {
            return Result.fail("请输入 1 到 100 字的找店需求");
        }
        Matcher request = REQUEST.matcher(message.trim());
        if (!request.matches() || request.group(1).contains("预算") || request.group(1).contains("人均")) {
            return Result.fail("试试：找茶餐厅，人均100元，有券吗？");
        }
        String keyword = request.group(1);
        Integer budget = request.group(2) == null ? null : Integer.valueOf(request.group(2));
        boolean needCoupon = request.group(3) != null;
        List<String> steps = new ArrayList<>();
        steps.add("searchShops");
        ShopSearchResult search = shops.search(new ShopSearchRequest(keyword, budget, 3));
        if (search.getError() != null) {
            return Result.fail(search.getError().getMessage());
        }
        List<ShopSummary> candidates = search.getShops();
        if (candidates == null || candidates.isEmpty()) {
            return Result.ok(new Answer("没找到符合条件的门店，试试缩短店名或放宽预算。", null, null, steps));
        }

        for (ShopSummary shop : candidates) {
            if (!needCoupon) {
                return Result.ok(new Answer("推荐 " + shop.getName(), shop, null, steps));
            }
            steps.add("listVouchers(" + shop.getId() + ")");
            VoucherOffer best = bestVoucher(shop.getId());
            if (best != null) {
                return Result.ok(new Answer(shop.getName() + " 有优惠：" + best.getTitle(), shop, best, steps));
            }
        }
        return Result.ok(new Answer("查了评分靠前的 " + candidates.size() + " 家店，暂未找到符合条件的券。",
                null, null, steps));
    }

    private VoucherOffer bestVoucher(Long shopId) {
        VoucherLookupResult result = vouchers.list(new VoucherLookupRequest(shopId, null));
        if (result.getError() != null || result.getVouchers() == null) {
            return null;
        }
        VoucherOffer best = null;
        for (VoucherOffer offer : result.getVouchers()) {
            if (offer == null || offer.getSaving() == null || offer.getSaving() <= 0) {
                continue;
            }
            if (best == null || offer.getSaving() > best.getSaving()) {
                best = offer;
            }
        }
        return best;
    }
}
