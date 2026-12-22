package com.hmdp.agent.shop.infrastructure;

import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyBatisShopSearchToolTest {
    private final ShopMapper mapper = mock(ShopMapper.class);
    private final MyBatisShopSearchTool tool = new MyBatisShopSearchTool(mapper);

    @Test
    void mapsShopRowsToPublicSummaries() {
        when(mapper.selectList(any())).thenReturn(Collections.singletonList(
                new Shop().setId(7L).setName("茶餐厅").setAvgPrice(100L).setScore(45)));

        assertEquals("茶餐厅", tool.search(new com.hmdp.agent.shop.api.ShopSearchRequest("茶", 120, 3))
                .getShops().get(0).getName());
        assertNull(tool.search(new com.hmdp.agent.shop.api.ShopSearchRequest("茶", 120, 3)).getError());
    }

    @Test
    void rejectsBlankKeywordsBeforeCallingMapper() {
        assertEquals("INVALID_REQUEST", tool.search(
                new com.hmdp.agent.shop.api.ShopSearchRequest(" ", null, 3)).getError().getCode());
        verify(mapper, org.mockito.Mockito.never()).selectList(any());
    }

    @Test
    void convertsMapperFailureToStableToolError() {
        when(mapper.selectList(any())).thenThrow(new IllegalStateException("database unavailable"));

        assertEquals("SHOP_SEARCH_FAILED", tool.search(
                new com.hmdp.agent.shop.api.ShopSearchRequest("茶", null, 3)).getError().getCode());
    }
}
