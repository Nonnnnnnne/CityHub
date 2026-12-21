package com.hmdp.agent.shop.infrastructure;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.agent.shop.api.ShopSearchRequest;
import com.hmdp.agent.shop.api.ShopSearchResult;
import com.hmdp.agent.shop.api.ShopSearchTool;
import com.hmdp.agent.shop.api.ShopSummary;
import com.hmdp.agent.shop.api.ToolError;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Mapper-backed implementation of the public shop search contract. */
@Component
public class MyBatisShopSearchTool implements ShopSearchTool {
    private static final int DEFAULT_LIMIT = 3;
    private static final int MAX_LIMIT = 10;

    private final ShopMapper shops;

    public MyBatisShopSearchTool(ShopMapper shops) {
        this.shops = shops;
    }

    @Override
    public ShopSearchResult search(ShopSearchRequest request) {
        if (request == null || request.getKeyword() == null || request.getKeyword().trim().isEmpty()) {
            return failure("INVALID_REQUEST", "keyword is required");
        }
        if (request.getMaxAvgPrice() != null && request.getMaxAvgPrice() < 0) {
            return failure("INVALID_REQUEST", "maxAvgPrice must not be negative");
        }

        String keyword = request.getKeyword().trim();
        int limit = request.getLimit() <= 0 ? DEFAULT_LIMIT : Math.min(request.getLimit(), MAX_LIMIT);
        try {
            QueryWrapper<Shop> query = new QueryWrapper<>();
            query.select("id", "name", "address", "avg_price", "score", "open_hours")
                    .like("name", keyword)
                    .le(request.getMaxAvgPrice() != null, "avg_price", request.getMaxAvgPrice())
                    .orderByDesc("score")
                    .orderByAsc("id")
                    .last("LIMIT " + limit);

            List<Shop> rows = shops.selectList(query);
            List<ShopSummary> summaries = new ArrayList<>();
            if (rows != null) {
                for (Shop shop : rows) {
                    summaries.add(new ShopSummary(shop.getId(), shop.getName(), shop.getAddress(),
                            shop.getAvgPrice(), shop.getScore(), shop.getOpenHours()));
                }
            }
            return new ShopSearchResult(summaries, null);
        } catch (RuntimeException ex) {
            return failure("SHOP_SEARCH_FAILED", "shop search is temporarily unavailable");
        }
    }

    private ShopSearchResult failure(String code, String message) {
        return new ShopSearchResult(Collections.<ShopSummary>emptyList(), new ToolError(code, message));
    }
}
