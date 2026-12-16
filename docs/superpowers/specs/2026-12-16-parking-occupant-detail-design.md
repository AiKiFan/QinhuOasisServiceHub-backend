# 管理员查看车位占用者详情 — 设计文档

> 日期：2026-12-16
> 状态：已获用户批准（采用方案A）
> 范围：后端 `QinhuOasisServiceHub-backend` + 前端 `QinhuOasisServiceHub-frontend`

## 一、需求

在 `pages/parking/detail` 页，管理员点击**已占用**车位时，不再弹出「车位已被占用」提示，
而是展示占用者的详细信息。

用户已确认显示以下内容：

| 分类 | 字段 |
| --- | --- |
| 车主身份 | 昵称、用户名、手机号、邮箱 |
| 停车信息 | 完整车牌号（不脱敏）、入场时间、已停时长 |
| 关联订单 | 订单号、订单状态、当前预估费用 |

已确认**仅做查看**，不做管理员强制释放/结算。

## 二、方案选择

**采用方案A：新增管理员专用接口，点按时按需拉取。**

被否决的方案：

- **方案B**（在现有车位列表接口内嵌占用者信息，按请求角色决定是否填充）：
  现有 `GET /parking/zones/{zoneId}/spots` 是**匿名可访问**的。让同一个公开接口的
  响应结构随角色变化，会带来缓存歧义、测试复杂化，以及"漏加角色判断即泄露 PII"
  的风险。
- **方案C**（独立管理端车位页）：超出需求范围。

方案A 的最小边界：公开接口保持不变，PII 只从需要管理员权限的独立接口流出。

## 三、后端设计

### 3.1 新增 DTO `ParkingOccupantVO`

字段：`spotId`、`spotCode`、`vehicleNo`（完整）、`startTime`、`parkedHours`、
`nickname`、`username`、`phone`、`email`、
`orderNo`、`orderStatus`、`estimatedFee`。

### 3.2 新增接口

```
GET /parking/admin/spots/{spotId}/occupant
```

- 内部调用 `requireAdmin()`（沿用 `FeedbackController` 既有写法）
- 未登录 → 401；非管理员 → 403；车位空闲/不存在/无占用者 → 对应业务异常
- 关联订单可能为空（如订单被软删），此时订单相关字段留空，**不抛错**

### 3.3 费用计算抽取

`solveSpot` 中"向上取整、不足 1 小时按 1 小时"的计费逻辑，本次要在两处使用。
抽取为私有方法 `calculateFee(spot, zone)`，`settleSpot` 改为调用它，行为保持不变。
目的是避免两份实现随时间漂移。

### 3.4 错误码

复用现有 `ResultCode`：`UNAUTHORIZED`(401)、`FORBIDDEN`(403)、`NOT_FOUND`(404)、
`PARKING_STOCK_EMPTY`(4001，用于"该车位当前空闲，无占用者")。

## 四、前端设计

`pages/parking/detail.vue` 的 `onSpotTap`：

```
status === 0            → 走现有预约流程
是自己的车位            → 走现有结算流程
非空闲 且 非本人：
    是管理员 → 调新接口，弹「占用者详情」弹窗
    否则     → 维持现有「车位已被占用」提示
```

- 弹窗复用页面内既有的 `.interpreter-overlay` / `.interpreter-dialog` / `.interpreter-row` 样式
- `api/parking.js` 新增 `getSpotOccupant(spotId)`
- `utils/i18n.js` 中英文补充弹窗标题与字段标签
- 接口失败时（如 403）降级回「车位已被占用」提示，不白屏

## 五、测试

- **单元测试** `ParkingOccupantTest`：
  - 正常返回占用者与订单字段
  - 车位空闲 → 抛业务异常
  - 车位不存在 → 抛业务异常
  - 有占用者但 `userId` 为空 → 抛业务异常
  - 关联订单为空 → 不抛错，订单字段留空
  - 抽取出的 `calculateFee` 与 `settleSpot` 结果一致（不足 1 小时按 1 小时、向上取整）
- **冒烟测试** `SmokeIT` 增补：未登录访问返回 401、普通用户返回 403、管理员返回 200 且字段齐全

## 六、匿名车位列表的隐私泄露（已按方案A修复）

### 6.1 问题

`GET /parking/zones/{zoneId}/spots` 允许匿名访问，但响应体携带完整 `vehicleNo`、
`userId`、`startTime`。前端的车牌脱敏 `maskPlate()` 在**客户端**执行，只遮蔽显示层；
直接调用接口即可拿到全场车牌、车主 ID 与入场时间。

已用 `ParkingSpotPrivacyIT` 固化证据（最初写成"复现期断言"，修复后改写为反向断言）。

### 6.2 修复方式：按归属过滤，而非按角色

**关键：不能按角色一刀切过滤。** 普通用户点击自己的车位需要这些字段才能结算：

- `spot.userId` → 前端 `isMySpot()` 判断是否本人车位
- `spot.startTime` → 计算停车时长与费用
- `spot.vehicleNo` → 结算弹窗展示车牌

若对普通用户全部剔除，结算流程会被弄坏。

因此过滤依据是**归属**：仅当 `requesterId != null && requesterId.equals(spot.getUserId())`
时才下发三个字段，否则置 null。

| 请求者 | 自己的车位 | 他人的车位 |
| --- | --- | --- |
| 匿名（requesterId = null） | — | 无三字段 |
| 登录用户 | **保留** | 无三字段 |
| 管理员 | 保留 | 无三字段（详情走 `/admin/spots/{id}/occupant`） |

匿名时没有任何车位归属本人，因此全部剔除，泄露被堵死。

### 6.3 涉及改动

- `ParkingService.getZoneSpots(Long zoneId, Long requesterId)`：新增请求者参数
- `ParkingController.getZoneSpots`：传入 `LoginUser.getUserId()`（未登录为 null）
- `ParkingServiceImpl`：新增 `toSpotVO(spot, requesterId)` 重载做归属过滤
- 仅过滤 `vehicleNo` / `userId` / `startTime` / `plannedEndTime` / `actualEndTime`；
  `id` / `zoneId` / `spotCode` / `status` / `chargerType` 保留，否则前端无法渲染网格

### 6.4 测试

- `ParkingSpotPrivacyTest`（6 个单元测试）：匿名全剔除、自己的车位保留、他人车位剔除、
  非隐私字段保留、边界
- `ParkingSpotPrivacyIT`（4 个集成测试）：匿名 / 非车主登录 / 车主本人三种视角的真实
  HTTP 断言

## 七、提交约定

按用户要求，本次改动**不自行 commit**，完成后列出改动由用户决定。
