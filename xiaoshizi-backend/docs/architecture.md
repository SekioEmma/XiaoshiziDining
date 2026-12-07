# 小石子后端边界与 UPC Pocket 接入预留

## 当前运行方式

后端仍是一个 Spring Boot 进程、一套独立数据库和一份 JAR。拆分的是代码职责，不是部署。Android 独立版继续使用现有 `/api/xiaoshizi/v1`；本次不改客户端、不新增迁移、不切换演示目录默认值。

| 包 | 负责 | 不负责 |
| --- | --- | --- |
| `api` | 统一响应、异常映射、防缓存响应头、请求 ID、进程内限流 | 账号、目录和评价规则 |
| `identity` | 社区账号、独立业务会话；CAS 流程、票据校验适配 | 餐厅和评价数据 |
| `catalog` | 演示/正式模式，管理员本地 CSV 导入、楼层 ID、演示种子 | 公网导入、账号和评价修改 |
| `food` | `FoodCatalog` 读目录和摘要，`ReviewService` 处理评价、点赞和事务，`FoodPaging` 维持分页契约 | 解析学校票据、签发会话、修改目录 |

`FoodController` 通过 `DiningIdentity` 解析小石子会话；评价只看到本地用户 ID 和昵称，不依赖账号记录、密钥或 CAS 实现。目录与评价读取同一个 `CatalogMode`。进程内的限流和 CAS 待认证状态没有改变；如未来改为多实例部署，先确定共享限流与认证状态方案。

成功和失败响应沿用 `requestId`，并在 `X-Request-Id` 响应头提供同一个服务端生成的值，便于对照日志。不要记录 Authorization、请求正文、CAS 回调参数、学校身份或用户密码；现有部署默认也不开访问日志。

## 并入 UPC Pocket 时的接线位置

1. **宿主先换数据来源，不先合并账号或数据库。** [开发版 FoodReviewPlugin](https://github.com/Infinitemoonx/UPCPocketx/blob/e0c4a35684f035be829832ef14d65882a56e05f8/feature/foodreview/src/main/kotlin/com/upcpocket/app/foodreview/FoodReviewPlugin.kt) 的能力是 `foodreview.store`，[XiaoshiziAuthPlugin](https://github.com/Infinitemoonx/UPCPocketx/blob/e0c4a35684f035be829832ef14d65882a56e05f8/core/xiaoshizi-auth/src/main/kotlin/com/upcpocket/app/xiaoshizi/auth/XiaoshiziAuthPlugin.kt) 的能力是 `xiaoshizi.auth.repository`。独立版 `XiaoshiziBackend` 已经暴露远程 `FoodReviewStore` 和 `XiaoshiziAuthRepository`。未来由宿主装配代码将两个能力接到同一小石子 API 和同一份小石子会话，并负责刷新、页面生命周期和关闭。开发版 `FoodReviewService` 仍从静态演示目录取食堂和窗口，所以仅替换 `FoodReviewRepository` 不会显示正式目录。主仓库在本次对比的提交尚无这些插件，届时需要把插件模块和宿主接线一起评估。
2. **学校账号还是另一个信任边界。** [主项目 ADR 002](https://github.com/dlam12138/UPCPocket/blob/04c0f6969f7109254064c55f97d5201c27692252/docs/adr/002-account-generation-and-business-sessions.md) 将本机账号保存、学校验证和业务会话区分开。以后如需宿主触发统一登录，应明确签发方、目标业务、授权、有效期、单次使用/撤销，以及宿主换号、删号、改密和迟到结果的失效规则；不直接接受 UPC Pocket 本机账号引用或其他业务的 token，不传校园密码，不以用户名自动关联社区账号和校园账号。
3. **只预留内部接点。** `CasTicketValidator` 校验学校票据，`SchoolSessionIssuer` 在 CAS 完成验证和本机发起者校验后接收服务端派生的校园主体引用，再签发小石子会话。它仅用于现有 CAS 信任域，不是宿主可调用的 API。未来宿主若采用不同签发方，单独做验证和主体映射，不拿宿主传入的值调用这个接口。没有新增宿主 token 兑换路由、共享凭据或后门；学校 CAS 仍默认关闭。

## 回归检查

```bash
./xiaoshizi-backend/gradlew -p xiaoshizi-backend test bootJar
python3 xiaoshizi-backend/scripts/check-catalog-import.py
```

测试用临时 H2、合成目录和本地测试账号。CAS 流程测试使用替身模拟票据校验，不联系学校。联入宿主前，再单独验收宿主换号/删除/revoke、真实授权流程和 Android 真机操作；本轮无需这些前置条件。
