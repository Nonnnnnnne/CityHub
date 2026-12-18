package com.hmdp.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.mapper.VoucherMapper;
import lombok.Data;
import lombok.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
public class ShopAgentController {
    private static final Pattern REQUEST = Pattern.compile(
            "^(?:帮我)?(?:找找|找|查查|查)?([^，,。？！?\\s%_\\\\]{1,32}?)(?:[，, ]*(?:人均|预算)(?:不超过|最多)?([0-9]{1,5})元?(?:以内)?)?" +
            "(?:[，, ]*(有优惠券的店|有券的店|有没有优惠券|有优惠券吗|有券吗|优惠券))?[？?。]?$");
    private final ShopMapper shops;
    private final VoucherMapper vouchers;

    public ShopAgentController(ShopMapper shops, VoucherMapper vouchers) {
        this.shops = shops;
        this.vouchers = vouchers;
    }

    @Data
    public static class Prompt {
        private String message;
    }

    @Value
    public static class Answer {
        String answer;
        Shop shop;
        Voucher voucher;
        List<String> steps;
    }

    @PostMapping("/agent/shop")
    public Result run(@RequestBody Prompt prompt) {
        String message = prompt.getMessage();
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
        List<Shop> candidates = searchShops(keyword, budget);
        if (candidates.isEmpty()) {
            return Result.ok(new Answer("没找到符合条件的门店，试试缩短店名或放宽预算。", null, null, steps));
        }

        // 按评分依次尝试。只有需要优惠且本店没有符合条件的券时才继续。
        for (Shop shop : candidates) {
            if (!needCoupon) {
                return Result.ok(new Answer("推荐 " + shop.getName(), shop, null, steps));
            }
            steps.add("listVouchers(" + shop.getId() + ")");
            Voucher best = bestVoucher(shop.getId());
            if (best != null) {
                return Result.ok(new Answer(shop.getName() + " 有优惠：" + best.getTitle(), shop, best, steps));
            }
        }
        return Result.ok(new Answer("查了评分靠前的 " + candidates.size() + " 家店，暂未找到符合条件的券。",
                null, null, steps));
    }

    List<Shop> searchShops(String keyword, Integer budget) {
        QueryWrapper<Shop> query = new QueryWrapper<>();
        query.select("id", "name", "address", "avg_price", "score", "open_hours")
                .like("name", keyword)
                .le(budget != null, "avg_price", budget)
                .orderByDesc("score").orderByAsc("id").last("LIMIT 3");
        return shops.selectList(query);
    }

    private Voucher bestVoucher(Long shopId) {
        List<Voucher> offers = vouchers.queryVoucherOfShop(shopId);
        LocalDateTime now = LocalDateTime.now();
        Voucher best = null;
        long saving = 0;
        for (Voucher offer : offers) {
            if (!Integer.valueOf(0).equals(offer.getType()) &&
                    !(Integer.valueOf(1).equals(offer.getType()) &&
                      offer.getStock() != null && offer.getStock() > 0 &&
                      offer.getBeginTime() != null && !now.isBefore(offer.getBeginTime()) &&
                      offer.getEndTime() != null && now.isBefore(offer.getEndTime()))) {
                continue;
            }
            if (offer.getPayValue() == null || offer.getActualValue() == null) {
                continue;
            }
            long diff = offer.getActualValue() - offer.getPayValue();
            if (diff > saving) {
                best = offer;
                saving = diff;
            }
        }
        return best;
    }
}
