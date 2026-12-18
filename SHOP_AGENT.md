# CityHub 找店助手

登录后调用 `POST /agent/shop`，请求头 `authorization` 使用现有登录 token。在 PowerShell 7 中将登录结果放进 `$token` 后运行以下示例。

```powershell
$body = @{ message = '找茶餐厅，人均100元，有券吗？' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/agent/shop' -Headers @{ authorization = $token } -ContentType 'application/json; charset=utf-8' -Body $body | ConvertTo-Json -Depth 6
```

示例库中的 103茶餐厅人均 80 元，50 元代金券售价 47.50 元。返回的 `data.answer` 是摘要，`data.shop` 和 `data.voucher` 是查询结果，`data.steps` 记录实际工具调用。券金额单位为分，门店评分除以 10 后为五星制。

## 支持的问法

- `103茶餐厅` 只按店名搜索。
- `找茶餐厅，人均100元` 将门店人均价限制在 100 元以内。
- `找茶餐厅，有券吗？` 增加查券步骤。预算限制只作用于门店人均价。

参考 [Pi Agent 的工具循环](https://github.com/earendil-works/pi-mono/tree/main/packages/agent)，本版用本地规则决定下一步，无需模型密钥。仅支持上述格式及相近表达，每次请求独立处理。

先按名称匹配，取评分最高的三家店。需要券时逐店查，遇到首家有正面额差价优惠的店就停止，在该店选面额与售价差额最大的券。只查上架券，秒杀券还需在活动期内且有库存。结果未核验个人购买资格或具体使用规则，库存可能变化。助手不会领券、下单或付款。

运行 `mvn -Dtest=ShopAgentControllerTest test` 可单独验证规则和工具调用。
