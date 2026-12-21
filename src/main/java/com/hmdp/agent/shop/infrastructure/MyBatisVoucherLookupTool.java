package com.hmdp.agent.shop.infrastructure;

import com.hmdp.agent.shop.api.ToolError;
import com.hmdp.agent.shop.api.VoucherLookupRequest;
import com.hmdp.agent.shop.api.VoucherLookupResult;
import com.hmdp.agent.shop.api.VoucherLookupTool;
import com.hmdp.agent.shop.api.VoucherOffer;
import com.hmdp.entity.Voucher;
import com.hmdp.mapper.VoucherMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Mapper-backed implementation that exposes only usable voucher data. */
@Component
public class MyBatisVoucherLookupTool implements VoucherLookupTool {
    private final VoucherMapper vouchers;

    public MyBatisVoucherLookupTool(VoucherMapper vouchers) {
        this.vouchers = vouchers;
    }

    @Override
    public VoucherLookupResult list(VoucherLookupRequest request) {
        if (request == null || request.getShopId() == null || request.getShopId() <= 0) {
            return failure("INVALID_REQUEST", "shopId must be positive");
        }
        LocalDateTime asOf = request.getAsOf() == null ? LocalDateTime.now() : request.getAsOf();
        try {
            List<VoucherOffer> offers = new ArrayList<>();
            List<Voucher> rows = vouchers.queryVoucherOfShop(request.getShopId());
            if (rows != null) {
                for (Voucher voucher : rows) {
                    if (!usable(voucher, asOf) || voucher.getPayValue() == null || voucher.getActualValue() == null) {
                        continue;
                    }
                    long saving = Math.max(0L, voucher.getActualValue() - voucher.getPayValue());
                    offers.add(new VoucherOffer(voucher.getId(), voucher.getShopId(), voucher.getTitle(),
                            voucher.getSubTitle(), voucher.getRules(), voucher.getPayValue(),
                            voucher.getActualValue(), voucher.getType(), voucher.getStock(),
                            voucher.getBeginTime(), voucher.getEndTime(), saving));
                }
            }
            return new VoucherLookupResult(offers, null);
        } catch (RuntimeException ex) {
            return failure("VOUCHER_LOOKUP_FAILED", "voucher lookup is temporarily unavailable");
        }
    }

    private boolean usable(Voucher voucher, LocalDateTime asOf) {
        if (voucher == null) {
            return false;
        }
        if (Integer.valueOf(0).equals(voucher.getType())) {
            return true;
        }
        return Integer.valueOf(1).equals(voucher.getType())
                && voucher.getStock() != null && voucher.getStock() > 0
                && voucher.getBeginTime() != null && !asOf.isBefore(voucher.getBeginTime())
                && voucher.getEndTime() != null && asOf.isBefore(voucher.getEndTime());
    }

    private VoucherLookupResult failure(String code, String message) {
        return new VoucherLookupResult(Collections.<VoucherOffer>emptyList(), new ToolError(code, message));
    }
}
